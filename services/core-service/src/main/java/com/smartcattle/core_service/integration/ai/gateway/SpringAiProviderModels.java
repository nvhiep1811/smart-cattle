package com.smartcattle.core_service.integration.ai.gateway;

import com.anthropic.backends.AnthropicBackend;
import com.anthropic.backends.Backend;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.models.messages.Usage;
import com.google.genai.Client;
import com.google.genai.errors.ApiException;
import com.google.genai.types.ClientOptions;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import com.google.genai.types.GenerateContentResponseUsageMetadata;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.models.completions.CompletionUsage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
import io.micrometer.observation.ObservationRegistry;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import okhttp3.OkHttpClient;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.anthropic.AnthropicSetup;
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
import org.springframework.ai.openai.setup.OpenAiSetup;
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
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.time.Duration;
import java.net.URI;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.http.client.ClientHttpResponse;
import javax.net.SocketFactory;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Official ChatModels only; tool declarations are data, never executable callbacks. */
public final class SpringAiProviderModels implements ProviderCall, AutoCloseable {
    /** Spring AI emits Prompt.toString() on empty responses; never let that reveal input or options. */
    private static final class PrivatePrompt extends Prompt {
        PrivatePrompt(List<Message> messages, ChatOptions options) { super(messages, options); }
        @Override public String toString() { return "AI prompt [REDACTED]"; }
    }
    private record Entry(ChatModel model, Function<GenerationRequest, ChatOptions> options) { }
    static final Map<Provider, String> ENDPOINTS = Map.of(Provider.OPENAI, "https://api.openai.com/v1",
            Provider.ANTHROPIC, "https://api.anthropic.com", Provider.GEMINI, "https://generativelanguage.googleapis.com",
            Provider.DEEPSEEK, "https://api.deepseek.com");
    // Even on an OkHttp DIRECT route, the default JDK socket can select a SOCKS proxy.
    private static final SocketFactory DIRECT_SOCKETS = new SocketFactory() {
        @Override public Socket createSocket() { return new Socket(Proxy.NO_PROXY); }

        @Override public Socket createSocket(String host, int port) throws IOException {
            return connect(new InetSocketAddress(host, port), null);
        }

        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return connect(new InetSocketAddress(host, port), null);
        }

        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException {
            return connect(new InetSocketAddress(host, port), new InetSocketAddress(local, localPort));
        }

        @Override public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort) throws IOException {
            return connect(new InetSocketAddress(host, port), new InetSocketAddress(local, localPort));
        }

        private Socket connect(InetSocketAddress remote, InetSocketAddress local) throws IOException {
            Socket socket = createSocket();
            try {
                if (local != null) socket.bind(local);
                socket.connect(remote);
                return socket;
            } catch (IOException | RuntimeException failure) {
                try { socket.close(); } catch (IOException closeFailure) { failure.addSuppressed(closeFailure); }
                throw failure;
            }
        }
    };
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
    private final Clock clock;
    private final Map<Route, Entry> entries = new ConcurrentHashMap<>();
    private final List<AutoCloseable> resources = new ArrayList<>();

    public SpringAiProviderModels(PlatformCredentialResolver credentials, List<Route> routes) {
        this(credentials, routes, ENDPOINTS);
    }
    // Endpoint overrides: tests, and the dev-only allowlisted OpenAI relay (OpenAiEndpointOverride); never user input.
    SpringAiProviderModels(PlatformCredentialResolver credentials, List<Route> routes, Map<Provider, String> endpoints) {
        this(credentials::resolve, routes, endpoints, Clock.systemUTC());
    }
    SpringAiProviderModels(Function<Provider, String> credentials, List<Route> routes) { this(credentials, routes, ENDPOINTS, Clock.systemUTC()); }
    SpringAiProviderModels(Function<Provider, String> credentials, List<Route> routes, Map<Provider, String> endpoints) {
        this(credentials, routes, endpoints, Clock.systemUTC());
    }
    SpringAiProviderModels(Function<Provider, String> credentials, List<Route> routes, Map<Provider, String> endpoints, Clock clock) {
        this.credentials = credentials; this.endpoints = Map.copyOf(endpoints);
        this.clock = Objects.requireNonNull(clock);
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
                var http = noRedirectOkHttp(route.timeout(), dispatcher);
                var openAi = OpenAiSetup.setupSyncClient(endpoint, key, null, null, null, null, false, false,
                        route.model(), route.timeout(), 0, null, null, ObservationRegistry.NOOP, null,
                        List.of(builder -> builder.dispatcherExecutorService(dispatcher)
                                .maxIdleConnections(0).keepAliveDuration(Duration.ofSeconds(1))))
                        .withOptions(options -> options.httpClient(openAiHttpClient(http)));
                resources.add(openAi::close);
                var defaults = OpenAiChatOptions.builder().apiKey(key).baseUrl(endpoint).model(route.model())
                        .timeout(route.timeout()).maxRetries(0).maxTokens(2048).temperature(0.1).store(false).build();
                var model = OpenAiChatModel.builder().openAiClient(openAi).openAiClientAsync(openAi.async())
                        .options(defaults).toolCallingManager(DECLARATIONS_ONLY)
                        .observationRegistry(ObservationRegistry.NOOP).build();
                yield new Entry(model, input -> {
                    var options = defaults.mutate().toolCallbacks(callbacks(input)).parallelToolCalls(false);
                    if (!input.functions().isEmpty()) options.toolChoice("required");
                    else options.responseFormat(OpenAiChatModel.ResponseFormat.builder()
                            .type(OpenAiChatModel.ResponseFormat.Type.JSON_OBJECT).build());
                    return options.build();
                });
            }
            case ANTHROPIC -> {
                var http = noRedirectOkHttp(route.timeout(), dispatcher);
                var backend = AnthropicBackend.builder().baseUrl(endpoint).apiKey(key).build();
                var anthropic = AnthropicSetup.setupSyncClient(endpoint, key, route.timeout(), 0, null, null,
                        ObservationRegistry.NOOP, null, dispatcher,
                        List.of(builder -> builder.maxIdleConnections(0).keepAliveDuration(Duration.ofSeconds(1))))
                        .withOptions(options -> options.httpClient(anthropicHttpClient(http, backend)));
                var defaults = AnthropicChatOptions.builder().apiKey(key).baseUrl(endpoint).model(route.model())
                        .timeout(route.timeout()).maxRetries(0).maxTokens(2048).temperature(0.1).build();
                var model = AnthropicChatModel.builder().anthropicClient(anthropic).anthropicClientAsync(anthropic.async())
                        .options(defaults).toolCallingManager(DECLARATIONS_ONLY)
                        .observationRegistry(ObservationRegistry.NOOP).build();
                resources.add(() -> { model.getAnthropicClient().close(); model.getAnthropicClientAsync().close(); });
                yield new Entry(model, input -> defaults.mutate().toolCallbacks(callbacks(input))
                        .disableParallelToolUse(true).build());
            }
            case GEMINI -> {
                var http = noRedirectOkHttp(route.timeout(), dispatcher);
                var client = Client.builder().apiKey(key).vertexAI(false)
                        .clientOptions(ClientOptions.builder().customHttpClient(http).build())
                        .httpOptions(HttpOptions.builder()
                        .baseUrl(endpoint).timeout(Math.toIntExact(route.timeout().toMillis()))
                        .retryOptions(HttpRetryOptions.builder().attempts(1).build()).build()).build();
                resources.add(client);
                var defaults = GoogleGenAiChatOptions.builder().model(route.model()).maxOutputTokens(2048)
                        .temperature(0.1).candidateCount(1).includeThoughts(false).includeExtendedUsageMetadata(true).build();
                var model = GoogleGenAiChatModel.builder().genAiClient(client).retryTemplate(noRetry)
                        .toolCallingManager(DECLARATIONS_ONLY).observationRegistry(ObservationRegistry.NOOP)
                        .options(defaults).build();
                yield new Entry(model, input -> {
                    var options = defaults.mutate().toolCallbacks(callbacks(input));
                    if (input.functions().isEmpty()) options.responseMimeType("application/json");
                    return options.build();
                });
            }
            case DEEPSEEK -> {
                HttpClient http = HttpClient.newBuilder().connectTimeout(route.timeout())
                        .proxy(HttpClient.Builder.NO_PROXY)
                        .followRedirects(HttpClient.Redirect.NEVER).build();
                resources.add(http);
                var factory = new JdkClientHttpRequestFactory(http); factory.setReadTimeout(route.timeout());
                var api = DeepSeekApi.builder().apiKey(key).baseUrl(endpoint)
                        .restClientBuilder(RestClient.builder().requestFactory(factory)
                                .requestInterceptor((request, body, execution) ->
                                        boundedResponse(execution.execute(request, body))))
                        .responseErrorHandler(new ResponseErrorHandler() {
                            @Override public boolean hasError(ClientHttpResponse response) throws IOException {
                                return response.getStatusCode().isError() || response.getStatusCode().is3xxRedirection();
                            }
                            @Override public void handleError(URI url, HttpMethod method,
                                                             ClientHttpResponse response) throws IOException {
                                HttpStatusCode code = response.getStatusCode();
                                if (code.is3xxRedirection()) {
                                    throw new GatewayAttemptFailure(FailureKind.NETWORK, AiFailureEvidence.COMPLETE_NO_RESULT);
                                }
                                Integer retryAfter = code.value() == 429
                                        ? retryAfterHeader(response.getHeaders().getFirst("Retry-After")) : null;
                                throw status(code.value(), retryAfter);
                            }
                        }).build();
                var defaults = DeepSeekChatOptions.builder().model(route.model()).maxTokens(2048).temperature(0.1).build();
                var model = DeepSeekChatModel.builder().deepSeekApi(api).retryTemplate(noRetry)
                        .toolCallingManager(DECLARATIONS_ONLY).observationRegistry(ObservationRegistry.NOOP)
                        .options(defaults).build();
                yield new Entry(model, input -> defaults.mutate().toolCallbacks(callbacks(input)).build());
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

    private static OkHttpClient noRedirectOkHttp(Duration timeout, ExecutorService dispatcher, Interceptor bodyGuard) {
        return new OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .socketFactory(DIRECT_SOCKETS)
                .dispatcher(new Dispatcher(dispatcher))
                .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
                .callTimeout(timeout).connectTimeout(timeout).readTimeout(timeout).writeTimeout(timeout)
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .addInterceptor(bodyGuard).build();
    }

    private OkHttpClient noRedirectOkHttp(Duration timeout, ExecutorService dispatcher) {
        return noRedirectOkHttp(timeout, dispatcher, boundedBody());
    }

    private static com.openai.core.http.HttpClient openAiHttpClient(OkHttpClient base) {
        return new com.openai.core.http.HttpClient() {
            @Override public com.openai.core.http.HttpResponse execute(com.openai.core.http.HttpRequest request,
                                                                      com.openai.core.RequestOptions requestOptions) {
                try {
                    OkHttpClient client = applyOpenAiTimeouts(base, requestOptions);
                    var body = request.body();
                    var okReq = new okhttp3.Request.Builder().url(request.url())
                            .method(request.method().name(), toOkHttpBody(
                                    body == null ? null : body.contentType(),
                                    body == null ? -1L : body.contentLength(),
                                    body == null ? null : body::writeTo,
                                    requiresBody(request.method().name())));
                    request.headers().names().forEach(name ->
                            request.headers().values(name).forEach(val -> okReq.addHeader(name, val)));
                    okhttp3.Response okRes = client.newCall(okReq.build()).execute();
                    var headers = com.openai.core.http.Headers.builder();
                    okRes.headers().names().forEach(name -> headers.put(name, okRes.headers().values(name)));
                    var builtHeaders = headers.build();
                    return new com.openai.core.http.HttpResponse() {
                        @Override public int statusCode() { return okRes.code(); }
                        @Override public com.openai.core.http.Headers headers() { return builtHeaders; }
                        @Override public InputStream body() {
                            return okRes.body() == null ? InputStream.nullInputStream() : okRes.body().byteStream();
                        }
                        @Override public void close() { okRes.close(); }
                    };
                } catch (IOException error) {
                    throw new OpenAIIoException("Request failed", error);
                } finally {
                    if (request.body() != null) request.body().close();
                }
            }

            @Override public CompletableFuture<com.openai.core.http.HttpResponse> executeAsync(
                    com.openai.core.http.HttpRequest request, com.openai.core.RequestOptions requestOptions) {
                return CompletableFuture.supplyAsync(() -> execute(request, requestOptions),
                        base.dispatcher().executorService());
            }

            @Override public void close() { base.connectionPool().evictAll(); }
        };
    }

    private static com.anthropic.core.http.HttpClient anthropicHttpClient(OkHttpClient base, Backend backend) {
        return new com.anthropic.core.http.HttpClient() {
            @Override public com.anthropic.core.http.HttpResponse execute(com.anthropic.core.http.HttpRequest request,
                                                                          com.anthropic.core.RequestOptions requestOptions) {
                com.anthropic.core.http.HttpRequest prepared = backend.prepareRequest(request);
                String rawBase = prepared.baseUrl() != null ? prepared.baseUrl() : backend.baseUrl();
                HttpUrl.Builder urlBuilder = HttpUrl.get(rawBase).newBuilder();
                prepared.pathSegments().forEach(urlBuilder::addPathSegment);
                prepared.queryParams().keys().forEach(key ->
                        prepared.queryParams().values(key).forEach(val -> urlBuilder.addQueryParameter(key, val)));
                com.anthropic.core.http.HttpRequest authorized = backend.authorizeRequest(
                        prepared.toBuilder().baseUrl(urlBuilder.build().toString()).build());
                try {
                    OkHttpClient client = applyAnthropicTimeouts(base, requestOptions);
                    var body = authorized.body();
                    var okReq = new okhttp3.Request.Builder().url(authorized.baseUrl())
                            .method(authorized.method().name(), toOkHttpBody(
                                    body == null ? null : body.contentType(),
                                    body == null ? -1L : body.contentLength(),
                                    body == null ? null : body::writeTo,
                                    requiresBody(authorized.method().name())));
                    authorized.headers().names().forEach(name ->
                            authorized.headers().values(name).forEach(val -> okReq.addHeader(name, val)));
                    okhttp3.Response okRes = client.newCall(okReq.build()).execute();
                    var headers = com.anthropic.core.http.Headers.builder();
                    okRes.headers().names().forEach(name -> headers.put(name, okRes.headers().values(name)));
                    var builtHeaders = headers.build();
                    return backend.prepareResponse(new com.anthropic.core.http.HttpResponse() {
                        @Override public int statusCode() { return okRes.code(); }
                        @Override public com.anthropic.core.http.Headers headers() { return builtHeaders; }
                        @Override public InputStream body() {
                            return okRes.body() == null ? InputStream.nullInputStream() : okRes.body().byteStream();
                        }
                        @Override public void close() { okRes.close(); }
                    });
                } catch (IOException error) {
                    throw new AnthropicIoException("Request failed", error);
                } finally {
                    if (authorized.body() != null) authorized.body().close();
                }
            }

            @Override public CompletableFuture<com.anthropic.core.http.HttpResponse> executeAsync(
                    com.anthropic.core.http.HttpRequest request, com.anthropic.core.RequestOptions requestOptions) {
                return CompletableFuture.supplyAsync(() -> execute(request, requestOptions),
                        base.dispatcher().executorService());
            }

            @Override public void close() { backend.close(); base.connectionPool().evictAll(); }
        };
    }

    private static OkHttpClient applyOpenAiTimeouts(OkHttpClient base, com.openai.core.RequestOptions options) {
        if (options == null || options.getTimeout() == null) return base;
        var t = options.getTimeout();
        return base.newBuilder().connectTimeout(t.connect()).readTimeout(t.read())
                .writeTimeout(t.write()).callTimeout(t.request()).build();
    }

    private static OkHttpClient applyAnthropicTimeouts(OkHttpClient base, com.anthropic.core.RequestOptions options) {
        if (options == null || options.getTimeout() == null) return base;
        var t = options.getTimeout();
        return base.newBuilder().connectTimeout(t.connect()).readTimeout(t.read())
                .writeTimeout(t.write()).callTimeout(t.request()).build();
    }

    private static boolean requiresBody(String method) {
        return "POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method);
    }

    private static okhttp3.RequestBody toOkHttpBody(String contentType, long contentLength,
                                                    Consumer<OutputStream> writer, boolean requiresBody) {
        if (writer == null) return requiresBody ? okhttp3.RequestBody.create("", null) : null;
        okhttp3.MediaType mediaType = contentType == null ? null : okhttp3.MediaType.parse(contentType);
        return new okhttp3.RequestBody() {
            @Override public okhttp3.MediaType contentType() { return mediaType; }
            @Override public long contentLength() { return contentLength; }
            @Override public void writeTo(BufferedSink sink) throws IOException { writer.accept(sink.outputStream()); }
        };
    }

    private Interceptor boundedBody() {
        return chain -> {
            var response = chain.proceed(chain.request());
            int code = response.code();
            if (code >= 300 && code <= 399) {
                try (response) { throw new GatewayAttemptFailure(FailureKind.NETWORK, AiFailureEvidence.COMPLETE_NO_RESULT); }
            }
            if (!response.isSuccessful()) {
                Integer retryAfter = code == 429 ? retryAfterHeader(response.header("Retry-After")) : null;
                try (response) { throw status(code, retryAfter); }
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
    private ClientHttpResponse boundedResponse(ClientHttpResponse response) throws IOException {
        // Close the stream first: JdkClientHttpResponse.close() otherwise drains an unbounded tail.
        try (response; InputStream input = response.getBody()) {
            HttpStatusCode code = response.getStatusCode();
            if (code.is3xxRedirection()) {
                throw new GatewayAttemptFailure(FailureKind.NETWORK, AiFailureEvidence.COMPLETE_NO_RESULT);
            }
            // HTTP error evidence wins over body size; never decode a provider error body.
            if (code.isError()) {
                Integer retryAfter = code.value() == 429
                        ? retryAfterHeader(response.getHeaders().getFirst("Retry-After")) : null;
                throw status(code.value(), retryAfter);
            }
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
    private GatewayAttemptFailure classify(RuntimeException error) {
        Throwable current = error;
        for (int i = 0; current != null && i < 8; i++, current = current.getCause()) {
            if (current instanceof GatewayAttemptFailure classified) return classified;
            if (current instanceof OpenAIServiceException service) return status(service.statusCode(), null);
            if (current instanceof AnthropicServiceException service) return status(service.statusCode(), null);
            if (current instanceof ApiException service) return status(service.code(), null);
            if (current instanceof HttpStatusCodeException service) {
                HttpHeaders headers = service.getResponseHeaders();
                Integer retryAfter = service.getStatusCode().value() == 429 && headers != null
                        ? retryAfterHeader(headers.getFirst("Retry-After")) : null;
                return status(service.getStatusCode().value(), retryAfter);
            }
            if (current instanceof OpenAIInvalidDataException || current instanceof AnthropicInvalidDataException
                    || current instanceof NoSuchElementException || current instanceof JsonProcessingException)
                return structured();
            if (current instanceof IOException) return new GatewayAttemptFailure(FailureKind.NETWORK, AiFailureEvidence.UNKNOWN);
        }
        return new GatewayAttemptFailure(FailureKind.INTERNAL, AiFailureEvidence.UNKNOWN);
    }

    private static GatewayAttemptFailure status(int status, Integer retryAfterSeconds) {
        FailureKind kind = status == 401 || status == 403 ? FailureKind.AUTHENTICATION
                : status == 429 ? FailureKind.RATE_LIMIT : status >= 500 && status <= 599 ? FailureKind.SERVER : FailureKind.INVALID_INPUT;
        return new GatewayAttemptFailure(kind, AiFailureEvidence.COMPLETE_NO_RESULT,
                kind == FailureKind.RATE_LIMIT ? retryAfterSeconds : null);
    }

    private Integer retryAfterHeader(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        if (trimmed.chars().allMatch(c -> c >= '0' && c <= '9')) {
            try {
                long seconds = Long.parseLong(trimmed);
                if (seconds <= 0) return null;
                return Math.toIntExact(Math.min(seconds, AiProviderFailure.MAX_RETRY_AFTER_SECONDS));
            } catch (NumberFormatException overflow) {
                return AiProviderFailure.MAX_RETRY_AFTER_SECONDS;
            }
        }
        try {
            Instant target = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delay = Duration.between(clock.instant(), target);
            if (delay.isZero() || delay.isNegative()) return null;
            long seconds = delay.getSeconds() + (delay.getNano() > 0 ? 1L : 0L);
            return Math.toIntExact(Math.min(Math.max(seconds, 1L), AiProviderFailure.MAX_RETRY_AFTER_SECONDS));
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
    @Override public void close() {
        for (int i = resources.size() - 1; i >= 0; i--) try { resources.get(i).close(); } catch (Exception ignored) { }
        resources.clear(); entries.clear();
    }
}
