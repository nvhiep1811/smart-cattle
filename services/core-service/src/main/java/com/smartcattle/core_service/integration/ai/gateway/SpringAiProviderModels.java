package com.smartcattle.core_service.integration.ai.gateway;

import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.models.messages.Usage;
import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.types.ClientOptions;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.openai.errors.OpenAIServiceException;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.models.completions.CompletionUsage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
import io.micrometer.observation.ObservationRegistry;
import okhttp3.Interceptor;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.ResponseBody;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.deepseek.DeepSeekChatModel;
import org.springframework.ai.deepseek.DeepSeekChatOptions;
import org.springframework.ai.deepseek.api.DeepSeekApi;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.time.Duration;
import java.net.URI;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.http.client.ClientHttpResponse;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Official ChatModels only; tool declarations are data, never executable callbacks. */
public final class SpringAiProviderModels implements ProviderCall, AutoCloseable {
    /** Spring AI emits Prompt.toString() on empty responses; never let that reveal input or options. */
    private static final class PrivatePrompt extends Prompt {
        PrivatePrompt(List<Message> messages, ChatOptions options) { super(messages, options); }
        @Override public String toString() { return "AI prompt [REDACTED]"; }
    }
    private record Entry(ChatModel model, Function<GenerationRequest, ChatOptions> options) { }
    private static final Map<Provider, String> ENDPOINTS = Map.of(Provider.OPENAI, "https://api.openai.com/v1",
            Provider.ANTHROPIC, "https://api.anthropic.com", Provider.GEMINI, "https://generativelanguage.googleapis.com",
            Provider.DEEPSEEK, "https://api.deepseek.com");
    private static final ToolCallingManager DECLARATIONS_ONLY = new ToolCallingManager() {
        @Override public List<ToolDefinition> resolveToolDefinitions(ToolCallingChatOptions options) {
            return options.getToolCallbacks().stream().map(ToolCallback::getToolDefinition).toList();
        }
        @Override public ToolExecutionResult executeToolCalls(Prompt prompt, ChatResponse response) {
            throw new IllegalStateException("Model tool execution is forbidden");
        }
    };
    private final Function<Provider, String> credentials;
    private final Map<Provider, String> endpoints;
    private final Map<Route, Entry> entries = new ConcurrentHashMap<>();
    private final List<AutoCloseable> resources = new ArrayList<>();

    public SpringAiProviderModels(PlatformCredentialResolver credentials, List<Route> routes) {
        this(credentials, routes, ENDPOINTS);
    }
    // Test seam: endpoint overrides are never bound to user inputs or environment.
    SpringAiProviderModels(PlatformCredentialResolver credentials, List<Route> routes, Map<Provider, String> endpoints) {
        this(credentials::resolve, routes, endpoints);
    }
    SpringAiProviderModels(Function<Provider, String> credentials, List<Route> routes) { this(credentials, routes, ENDPOINTS); }
    SpringAiProviderModels(Function<Provider, String> credentials, List<Route> routes, Map<Provider, String> endpoints) {
        this.credentials = credentials; this.endpoints = Map.copyOf(endpoints);
        try { for (Route route : routes) entries.computeIfAbsent(route, this::create); }
        catch (RuntimeException error) { close(); throw new GatewayAttemptFailure(FailureKind.CONFIGURATION, AiFailureEvidence.NO_DISPATCH); }
    }

    @Override public GenerationOutput call(Route route, GenerationRequest request) {
        Entry entry = entries.get(route);
        if (entry == null) throw new GatewayAttemptFailure(FailureKind.CONFIGURATION, AiFailureEvidence.NO_DISPATCH);
        try {
            String system = request.outputSchema() == null ? request.system() : request.system()
                    + "\nReturn JSON only, conforming to this schema:\n" + request.outputSchema();
            ChatResponse response = entry.model().call(new PrivatePrompt(List.of(new SystemMessage(system),
                    new UserMessage(request.user())), entry.options().apply(request)));
            return normalize(route.provider(), request, response);
        } catch (GatewayAttemptFailure error) { throw error; }
        catch (RuntimeException error) { throw classify(error); }
    }

    // Spring AI 2.0 deprecates ChatModel.Builder#toolCallingManager for removal but offers no builder
    // replacement yet. DECLARATIONS_ONLY must stay: it is what forbids the model from executing tools.
    // Revisit when Spring AI ships the replacement; do not swap it for a per-request option flag.
    @SuppressWarnings("removal")
    private Entry create(Route route) {
        String key = credentials.apply(route.provider()), endpoint = endpoints.get(route.provider());
        // Reject locally before any SDK/client construction; later SDK errors cannot prove no dispatch.
        FarmAiCredentialCipher.requireValidSecret(key);
        if (endpoint == null) throw new IllegalArgumentException("Missing provider endpoint");
        var dispatcher = Executors.newVirtualThreadPerTaskExecutor();
        resources.add(dispatcher::shutdownNow);
        RetryTemplate noRetry = new RetryTemplate(RetryPolicy.withMaxRetries(0));
        return switch (route.provider()) {
            case OPENAI -> {
                var defaults = OpenAiChatOptions.builder().apiKey(key).baseUrl(endpoint).model(route.model())
                        .timeout(route.timeout()).maxRetries(0).maxTokens(2048).temperature(0.1).store(false).build();
                var model = OpenAiChatModel.builder().options(defaults).toolCallingManager(DECLARATIONS_ONLY)
                        .observationRegistry(ObservationRegistry.NOOP)
                        .httpClientBuilderCustomizer(builder -> builder.dispatcherExecutorService(dispatcher)
                                .maxIdleConnections(0).keepAliveDuration(Duration.ofSeconds(1)).interceptor(boundedBody())).build();
                yield new Entry(model, input -> {
                    var options = OpenAiChatOptions.builder().toolCallbacks(callbacks(input)).parallelToolCalls(false);
                    if (!input.functions().isEmpty()) options.toolChoice("required");
                    else options.responseFormat(OpenAiChatModel.ResponseFormat.builder()
                            .type(OpenAiChatModel.ResponseFormat.Type.JSON_OBJECT).build());
                    return options.build();
                });
            }
            case ANTHROPIC -> {
                var defaults = AnthropicChatOptions.builder().apiKey(key).baseUrl(endpoint).model(route.model())
                        .timeout(route.timeout()).maxRetries(0).maxTokens(2048).temperature(0.1).build();
                var model = AnthropicChatModel.builder().options(defaults).toolCallingManager(DECLARATIONS_ONLY)
                        .observationRegistry(ObservationRegistry.NOOP)
                        .httpClientBuilderCustomizer(builder -> builder.dispatcherExecutorService(dispatcher)
                                .maxIdleConnections(0).keepAliveDuration(Duration.ofSeconds(1)).interceptor(boundedBody())).build();
                resources.add(() -> { model.getAnthropicClient().close(); model.getAnthropicClientAsync().close(); });
                yield new Entry(model, input -> AnthropicChatOptions.builder().toolCallbacks(callbacks(input))
                        .disableParallelToolUse(true).build());
            }
            case GEMINI -> {
                var http = new OkHttpClient.Builder().dispatcher(new Dispatcher(dispatcher))
                        .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
                        .callTimeout(route.timeout()).connectTimeout(route.timeout())
                        .readTimeout(route.timeout()).writeTimeout(route.timeout())
                        .retryOnConnectionFailure(false).addInterceptor(boundedBody()).build();
                var client = Client.builder().apiKey(key).vertexAI(false)
                        .clientOptions(ClientOptions.builder().customHttpClient(http).build())
                        .httpOptions(HttpOptions.builder()
                        .baseUrl(endpoint).timeout(Math.toIntExact(route.timeout().toMillis()))
                        .retryOptions(HttpRetryOptions.builder().attempts(1).build()).build()).build();
                resources.add(client);
                var model = GoogleGenAiChatModel.builder().genAiClient(client).retryTemplate(noRetry)
                        .toolCallingManager(DECLARATIONS_ONLY).observationRegistry(ObservationRegistry.NOOP)
                        .options(GoogleGenAiChatOptions.builder().model(route.model()).maxOutputTokens(2048)
                                .temperature(0.1).candidateCount(1).includeThoughts(false).includeExtendedUsageMetadata(true).build()).build();
                yield new Entry(model, input -> {
                    var options = GoogleGenAiChatOptions.builder().toolCallbacks(callbacks(input));
                    if (input.functions().isEmpty()) options.responseMimeType("application/json");
                    return options.build();
                });
            }
            case DEEPSEEK -> {
                HttpClient http = HttpClient.newBuilder().connectTimeout(route.timeout())
                        .followRedirects(HttpClient.Redirect.NEVER).build();
                resources.add(http);
                var factory = new JdkClientHttpRequestFactory(http); factory.setReadTimeout(route.timeout());
                var api = DeepSeekApi.builder().apiKey(key).baseUrl(endpoint)
                        .restClientBuilder(RestClient.builder().requestFactory(factory)
                                .requestInterceptor((request, body, execution) ->
                                        boundedResponse(execution.execute(request, body))))
                        .responseErrorHandler(new ResponseErrorHandler() {
                            @Override public boolean hasError(ClientHttpResponse response) throws IOException {
                                return response.getStatusCode().isError();
                            }
                            @Override public void handleError(URI url, HttpMethod method,
                                                             ClientHttpResponse response) throws IOException {
                                throw status(response.getStatusCode().value());
                            }
                        }).build();
                var model = DeepSeekChatModel.builder().deepSeekApi(api).retryTemplate(noRetry)
                        .toolCallingManager(DECLARATIONS_ONLY).observationRegistry(ObservationRegistry.NOOP)
                        .options(DeepSeekChatOptions.builder().model(route.model()).maxTokens(2048).temperature(0.1).build()).build();
                yield new Entry(model, input -> DeepSeekChatOptions.builder().toolCallbacks(callbacks(input)).build());
            }
        };
    }

    private static List<ToolCallback> callbacks(GenerationRequest input) {
        return input.functions().stream().map(definition -> (ToolCallback) new ToolCallback() {
            @Override public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder().name(definition.name()).description(definition.description())
                        .inputSchema(definition.inputSchema()).build();
            }
            @Override public String call(String arguments) { throw new IllegalStateException("Draft callback cannot execute"); }
        }).toList();
    }

    private static Interceptor boundedBody() {
        return chain -> {
            var response = chain.proceed(chain.request());
            if (!response.isSuccessful()) {
                try (response) { throw status(response.code()); }
            }
            var body = response.body();
            if (body == null) return response;
            byte[] bytes;
            try (body) { bytes = body.byteStream().readNBytes(65537); }
            if (bytes.length > 65536) throw structured();
            return response.newBuilder().body(ResponseBody.create(bytes, body.contentType())).build();
        };
    }

    /** Buffer only the bounded envelope, then release the transport before any JSON converter runs. */
    private static ClientHttpResponse boundedResponse(ClientHttpResponse response) throws IOException {
        // Close the stream first: JdkClientHttpResponse.close() otherwise drains an unbounded tail.
        try (response; InputStream input = response.getBody()) {
            HttpStatusCode code = response.getStatusCode();
            // HTTP error evidence wins over body size; never decode a provider error body.
            if (code.isError()) throw status(code.value());
            if (response.getHeaders().getContentLength() > 65536) throw structured();
            byte[] bytes = input.readNBytes(65537);
            if (bytes.length > 65536) throw structured();
            String text = response.getStatusText();
            HttpHeaders headers = HttpHeaders.readOnlyHttpHeaders(response.getHeaders());
            InputStream body = new ByteArrayInputStream(bytes);
            return new ClientHttpResponse() {
                @Override public HttpStatusCode getStatusCode() { return code; }
                @Override public String getStatusText() { return text; }
                @Override public HttpHeaders getHeaders() { return headers; }
                @Override public InputStream getBody() { return body; }
                @Override public void close() { }
            };
        }
    }

    private static GenerationOutput normalize(Provider provider, GenerationRequest request, ChatResponse response) {
        if (response == null || response.getResults().size() != 1) throw structured();
        var result = response.getResult();
        String finish = result.getMetadata().getFinishReason();
        boolean done = switch (provider) {
            // These Spring AI adapters expose the SDK enum name, not its wire value.
            case OPENAI, DEEPSEEK -> "STOP".equals(finish) || (!request.functions().isEmpty() && "TOOL_CALLS".equals(finish));
            case ANTHROPIC -> "end_turn".equals(finish) || (!request.functions().isEmpty() && "tool_use".equals(finish));
            case GEMINI -> "STOP".equals(finish);
        };
        if (!done) throw structured();
        var message = result.getOutput();
        Object refusal = message.getMetadata().get("refusal");
        if (refusal instanceof String value && !value.isBlank()) throw structured();
        String text = message.getText();
        var functions = message.getToolCalls().stream().map(call -> new FunctionDraft(call.name(), call.arguments())).toList();
        if (request.functions().isEmpty()) {
            if (!functions.isEmpty() || text == null || text.isBlank() || text.getBytes(StandardCharsets.UTF_8).length > 16384) throw structured();
        } else {
            if (functions.size() != 1 || (text != null && !text.isBlank())) throw structured();
            FunctionDraft draft = functions.getFirst();
            if (draft.arguments() == null || draft.arguments().getBytes(StandardCharsets.UTF_8).length > 32768
                    || request.functions().stream().noneMatch(function -> function.name().equals(draft.name()))) throw structured();
        }
        var usage = response.getMetadata().getUsage();
        Object nativeUsage = usage == null ? null : usage.getNativeUsage();
        Integer prompt = null, completion = null;
        // DefaultUsage may replace missing fields with zero and even supplies a non-null empty marker.
        // Only provider-native presence can distinguish unknown counts from a reported zero.
        if (provider == Provider.GEMINI && nativeUsage instanceof GenerateContentResponseUsageMetadata google) {
            prompt = google.promptTokenCount().orElse(null);
            completion = google.candidatesTokenCount().orElse(null);
        } else if (provider == Provider.DEEPSEEK && nativeUsage instanceof DeepSeekApi.Usage deepSeek) {
            prompt = deepSeek.promptTokens();
            completion = deepSeek.completionTokens();
        } else if ((provider == Provider.OPENAI && nativeUsage instanceof CompletionUsage)
                || (provider == Provider.ANTHROPIC && nativeUsage instanceof Usage)) {
            // These pinned SDKs require counts on their native usage object before conversion succeeds.
            prompt = usage.getPromptTokens();
            completion = usage.getCompletionTokens();
        }
        if ((prompt != null && prompt < 0) || (completion != null && completion < 0)) throw structured();
        return new GenerationOutput(text, functions, prompt, completion);
    }
    private static GatewayAttemptFailure structured() {
        return new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
    private static GatewayAttemptFailure classify(RuntimeException error) {
        Throwable current = error;
        for (int i = 0; current != null && i < 8; i++, current = current.getCause()) {
            if (current instanceof GatewayAttemptFailure classified) return classified;
            if (current instanceof OpenAIServiceException service) return status(service.statusCode());
            if (current instanceof AnthropicServiceException service) return status(service.statusCode());
            if (current instanceof ApiException service) return status(service.code());
            if (current instanceof HttpStatusCodeException service) return status(service.getStatusCode().value());
            if (current instanceof OpenAIInvalidDataException || current instanceof AnthropicInvalidDataException
                    || current instanceof NoSuchElementException || current instanceof JsonProcessingException)
                return structured();
            if (current instanceof IOException) return new GatewayAttemptFailure(FailureKind.NETWORK, AiFailureEvidence.UNKNOWN);
        }
        return new GatewayAttemptFailure(FailureKind.INTERNAL, AiFailureEvidence.UNKNOWN);
    }
    private static GatewayAttemptFailure status(int status) {
        FailureKind kind = status == 401 || status == 403 ? FailureKind.AUTHENTICATION
                : status == 429 ? FailureKind.RATE_LIMIT : status >= 500 && status <= 599 ? FailureKind.SERVER : FailureKind.INVALID_INPUT;
        return new GatewayAttemptFailure(kind, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
    @Override public void close() {
        for (int i = resources.size() - 1; i >= 0; i--) try { resources.get(i).close(); } catch (Exception ignored) { }
        resources.clear(); entries.clear();
    }
}
