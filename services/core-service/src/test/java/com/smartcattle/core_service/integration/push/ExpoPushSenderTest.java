package com.smartcattle.core_service.integration.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.integration.push.PushSender.Failure;
import com.smartcattle.core_service.integration.push.PushSender.Message;
import com.smartcattle.core_service.integration.push.PushSender.Outcome;
import com.smartcattle.core_service.integration.push.PushSender.Receipt;
import com.smartcattle.core_service.integration.push.PushSender.Ticket;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.context.support.ResourceBundleMessageSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/** Fake HTTP client drives the actual body subscriber; no network or provider credential is used. */
class ExpoPushSenderTest {
    private static final String TOKEN="ExpoPushToken[synthetic_installation_alpha_01]";
    private static final String ACCESS="synthetic-enhanced-token-never-send";
    private static final Instant NOW=Instant.parse("2026-11-10T00:00:00Z");
    private final ObjectMapper json=new ObjectMapper();
    private final HttpClient http=mock(HttpClient.class);
    private final List<HttpRequest> requests=new ArrayList<>();
    private final AtomicBoolean cancelledBody=new AtomicBoolean();
    private final Clock clock=Clock.fixed(NOW,ZoneOffset.UTC);
    private final ExpoPushSender sender;
    private final ResourceBundleMessageSource copy=new ResourceBundleMessageSource();

    ExpoPushSenderTest() {
        when(http.followRedirects()).thenReturn(HttpClient.Redirect.NEVER);
        copy.setBasename("messages");copy.setDefaultEncoding("UTF-8");
        sender=new ExpoPushSender(http,json,copy,ACCESS,Duration.ofMillis(200),4096,clock);
    }
    @AfterEach void close() { sender.close(); }
    private Message message() {return new Message(UUID.randomUUID(),UUID.randomUUID(),TOKEN,Locale.forLanguageTag("vi"),NOW.plusSeconds(3600));}

    @SuppressWarnings("unchecked")
    private void response(int code,String body,Map<String,List<String>> headers) {
        doAnswer(invocation->{
            requests.add(invocation.getArgument(0));
            var handler=invocation.<HttpResponse.BodyHandler<byte[]>>getArgument(1);
            var info=mock(HttpResponse.ResponseInfo.class);
            when(info.statusCode()).thenReturn(code);when(info.headers()).thenReturn(HttpHeaders.of(headers,(a,b)->true));
            var subscriber=handler.apply(info);
            subscriber.onSubscribe(new Flow.Subscription() {
                public void request(long count) { }
                public void cancel() {cancelledBody.set(true);}
            });
            if(!cancelledBody.get()) {
                subscriber.onNext(List.of(ByteBuffer.wrap(body.getBytes(StandardCharsets.UTF_8))));
                subscriber.onComplete();
            }
            return subscriber.getBody().toCompletableFuture().thenApply(bytes->{
                HttpResponse<byte[]> result=mock(HttpResponse.class);when(result.statusCode()).thenReturn(code);when(result.body()).thenReturn(bytes);
                return result;
            });
        }).when(http).sendAsync(any(HttpRequest.class),ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any());
    }
    private void response(int code,String body) {response(code,body,Map.of());}
    private String requestBody(HttpRequest request) {
        var bytes=new ByteArrayOutputStream();var done=new CompletableFuture<String>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription) {subscription.request(Long.MAX_VALUE);}
            public void onNext(ByteBuffer item) {byte[] chunk=new byte[item.remaining()];item.get(chunk);bytes.writeBytes(chunk);}
            public void onError(Throwable error) {done.completeExceptionally(error);}
            public void onComplete() {done.complete(bytes.toString(StandardCharsets.UTF_8));}
        });
        return done.join();
    }

    @Test void fixedAuthenticatedRequestContainsOnlyGenericCopyOpaqueEventAndBoundedExpiry() throws Exception {
        var message=message();response(200,"{\"data\":[{\"status\":\"ok\",\"id\":\"ticket-a\"}]}");
        assertThat(sender.send(List.of(message))).containsExactly(new Ticket(message.id(),Outcome.ACCEPTED,"ticket-a",Failure.NONE));
        assertThat(requests).hasSize(1);var request=requests.getFirst();
        assertThat(request.uri().toString()).isEqualTo("https://exp.host/--/api/v2/push/send");
        assertThat(request.headers().firstValue("Authorization")).contains("Bearer "+ACCESS);
        assertThat(request.timeout()).contains(Duration.ofMillis(200));
        var payload=json.readTree(requestBody(request));assertThat(payload.size()).isEqualTo(1);
        assertThat(payload.get(0).path("to").asText()).isEqualTo(TOKEN);
        assertThat(payload.get(0).path("data").size()).isEqualTo(1);
        assertThat(payload.get(0).at("/data/eventId").asText()).isEqualTo(message.eventId().toString());
        assertThat(payload.get(0).path("expiration").asLong()).isEqualTo(1794272400L);
        assertThat(payload.get(0).path("body").asText()).contains("Mở SmartCattle");
        assertThat(requestBody(request)).doesNotContain("farmId","userId","membershipId",message.id().toString(),ACCESS);
    }

    @Test void perMessageFailuresKeepOriginalIdentityAndNeverEchoProviderMessages() {
        var a=message();var b=message();response(200,"{\"data\":[{\"status\":\"error\",\"message\":\""+TOKEN+"\",\"details\":{\"error\":\"DeviceNotRegistered\"}},{\"status\":\"ok\",\"id\":\"ticket-b\"}]}");
        var result=sender.send(List.of(a,b));
        assertThat(result).containsExactly(new Ticket(a.id(),Outcome.REJECTED,null,Failure.DEVICE_NOT_REGISTERED),new Ticket(b.id(),Outcome.ACCEPTED,"ticket-b",Failure.NONE));
        assertThat(result.toString()).doesNotContain(TOKEN,ACCESS);
    }

    @ParameterizedTest @ValueSource(strings={"{}","{\"data\":[]}","{\"data\":[{\"status\":\"ok\"}]}","{\"data\":[{\"status\":\"ok\",\"id\":\"a\",\"id\":\"b\"}]}","{\"data\":[{\"status\":\"ok\",\"id\":\"a\"}]} {}"})
    void malformedOrAmbiguousTicketsCannotBeAccepted(String body) {
        var a=message();response(200,body);
        assertThat(sender.send(List.of(a))).containsExactly(new Ticket(a.id(),Outcome.RETRY,null,Failure.INVALID_RESPONSE));
    }

    @Test void partialBatchCannotAssignTheOnlyTicketToAnArbitraryRecipient() {
        var a=message();var b=message();response(200,"{\"data\":[{\"status\":\"ok\",\"id\":\"a\"}]}");
        assertThat(sender.send(List.of(a,b))).containsExactly(new Ticket(a.id(),Outcome.RETRY,null,Failure.INVALID_RESPONSE),new Ticket(b.id(),Outcome.RETRY,null,Failure.INVALID_RESPONSE));
    }

    @ParameterizedTest @ValueSource(strings={"00000000-0000-0000-0000-000000000001","ExponentPushToken[synthetic:opaque.value=]"})
    void officialOpaqueAndLegacyTokenFormatsAreNotMistakenForInvalidInput(String token) {
        var a=new Message(UUID.randomUUID(),UUID.randomUUID(),token,Locale.ENGLISH,NOW.plusSeconds(60));
        response(200,"{\"data\":[{\"status\":\"ok\",\"id\":\"ticket-a\"}]}");
        var result=assertDoesNotThrow(()->sender.send(List.of(a)));
        assertThat(result).containsExactly(new Ticket(a.id(),Outcome.ACCEPTED,"ticket-a",Failure.NONE));
    }

    @Test void repeatedReceiptIdCannotBindTwoMessagesToTheSameProviderReceipt() {
        var a=message();var b=message();response(200,"{\"data\":[{\"status\":\"ok\",\"id\":\"same-id\"},{\"status\":\"ok\",\"id\":\"same-id\"}]}");
        assertThat(sender.send(List.of(a,b))).containsExactly(new Ticket(a.id(),Outcome.RETRY,null,Failure.INVALID_RESPONSE),new Ticket(b.id(),Outcome.RETRY,null,Failure.INVALID_RESPONSE));
    }

    @ParameterizedTest @CsvSource({"429,RETRY,TEMPORARY","500,RETRY,TEMPORARY","503,RETRY,TEMPORARY","400,REJECTED,INVALID_PAYLOAD","401,REJECTED,UNAUTHORIZED","403,REJECTED,UNAUTHORIZED","302,REJECTED,INVALID_RESPONSE"})
    void httpFailureClassificationIsBoundedAndSanitized(int code,Outcome outcome,Failure failure) {
        var a=message();response(code,"{\"errors\":[{\"message\":\""+TOKEN+" "+ACCESS+"\"}]}");
        var tickets=sender.send(List.of(a));assertThat(tickets).containsExactly(new Ticket(a.id(),outcome,null,failure));
        assertThat(tickets.toString()).doesNotContain(TOKEN,ACCESS);
    }

    @Test void receiptLookupKeepsMissingIdsPendingAndDoesNotInventSuccess() throws Exception {
        response(200,"{\"data\":{\"ticket-a\":{\"status\":\"ok\"}}}");
        assertThat(sender.receipts(Set.of("ticket-a","ticket-b"))).isEqualTo(Map.of("ticket-a",new Receipt("ticket-a",Outcome.ACCEPTED,Failure.NONE)));
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst().uri().toString()).isEqualTo("https://exp.host/--/api/v2/push/getReceipts");
        assertThat(json.readTree(requestBody(requests.getFirst())).path("ids").size()).isEqualTo(2);
    }

    @Test void receiptErrorIsTypedWithoutChangingAnyInstallationHere() {
        response(200,"{\"data\":{\"ticket-a\":{\"status\":\"error\",\"message\":\""+TOKEN+"\",\"details\":{\"error\":\"DeviceNotRegistered\"}}}}");
        var result=sender.receipts(Set.of("ticket-a"));
        assertThat(result).isEqualTo(Map.of("ticket-a",new Receipt("ticket-a",Outcome.REJECTED,Failure.DEVICE_NOT_REGISTERED)));
        assertThat(result.toString()).doesNotContain(TOKEN);
    }

    @Test void negativeRateExceededReceiptIsDistinguishableFromLookupTransportFailure() {
        response(200,"{\"data\":{\"ticket-a\":{\"status\":\"error\",\"details\":{\"error\":\"MessageRateExceeded\"}}}}");
        var result = sender.receipts(Set.of("ticket-a")).get("ticket-a");
        assertThat(result.outcome()).isEqualTo(Outcome.RETRY);
        assertThat(result.failure().name()).isEqualTo("MESSAGE_RATE_EXCEEDED");
    }

    @Test void unknownReceiptIdentityCannotCompleteAnotherDelivery() {
        response(200,"{\"data\":{\"foreign-ticket\":{\"status\":\"ok\"}}}");
        assertThat(sender.receipts(Set.of("ticket-a"))).isEqualTo(Map.of("ticket-a",new Receipt("ticket-a",Outcome.RETRY,Failure.INVALID_RESPONSE)));
    }

    @Test void receiptRedirectIsTerminalAndNeverFollowed() {
        response(302,"{}");
        assertThat(sender.receipts(Set.of("ticket-a"))).isEqualTo(Map.of("ticket-a",new Receipt("ticket-a",Outcome.REJECTED,Failure.INVALID_RESPONSE)));
        assertThat(requests).hasSize(1);
    }

    @Test void streamedOversizeBodyIsCancelledBeforeJsonDecoding() {
        var a=message();response(200,"x".repeat(8192));
        assertThat(sender.send(List.of(a))).containsExactly(new Ticket(a.id(),Outcome.RETRY,null,Failure.INVALID_RESPONSE));
        assertThat(cancelledBody).isTrue();
    }

    @Test void declaredOversizeBodyIsRejectedWithoutConsumingIt() {
        var a=message();response(200,"{}",Map.of("Content-Length",List.of("1000000")));
        assertThat(sender.send(List.of(a))).containsExactly(new Ticket(a.id(),Outcome.RETRY,null,Failure.INVALID_RESPONSE));
        assertThat(cancelledBody).isTrue();
    }

    @Test void deadlineCancelsAnExchangeStalledAfterHeaders() {
        var a=message();var pending=new CompletableFuture<HttpResponse<byte[]>>();
        doReturn(pending).when(http).sendAsync(any(HttpRequest.class),ArgumentMatchers.<HttpResponse.BodyHandler<byte[]>>any());
        assertThat(sender.send(List.of(a))).containsExactly(new Ticket(a.id(),Outcome.RETRY,null,Failure.TEMPORARY));
        assertThat(pending.isCancelled()).isTrue();
    }

    @Test void expiredMessageIsNotHandedOffAndCannotShiftLiveTicketIdentity() throws Exception {
        var live=message();var expired=new Message(UUID.randomUUID(),UUID.randomUUID(),TOKEN,Locale.ENGLISH,NOW);
        response(200,"{\"data\":[{\"status\":\"ok\",\"id\":\"ticket-a\"}]}");
        assertThat(sender.send(List.of(expired,live))).containsExactly(new Ticket(expired.id(),Outcome.EXPIRED,null,Failure.EXPIRED),new Ticket(live.id(),Outcome.ACCEPTED,"ticket-a",Failure.NONE));
        assertThat(json.readTree(requestBody(requests.getFirst())).size()).isEqualTo(1);
    }

    @Test void malformedTokenAndOverlargeBatchesFailBeforeDispatchWithoutEchoingInput() {
        var invalid=new Message(UUID.randomUUID(),UUID.randomUUID(),"ExpoPushToken[bad\r\nvalue]",Locale.ENGLISH,NOW.plusSeconds(60));
        assertThatThrownBy(()->sender.send(List.of(invalid))).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("bad");
        assertThatThrownBy(()->sender.send(IntStream.range(0,101).mapToObj(i->message()).toList())).isInstanceOf(IllegalArgumentException.class);
        var a=message();assertThatThrownBy(()->sender.send(List.of(a,a))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->sender.receipts(IntStream.range(0,1001).mapToObj(i->"id-"+i).collect(Collectors.toSet()))).isInstanceOf(IllegalArgumentException.class);
        assertThat(requests).isEmpty();
    }

    @Test void loggingAMessageDoesNotExposeItsProviderToken() {assertThat(message().toString()).doesNotContain(TOKEN);}

    @Test void emptyInputAndClosedSenderCannotDispatch() {
        assertThat(sender.send(List.of())).isEmpty();assertThat(sender.receipts(Set.of())).isEmpty();
        sender.close();sender.close();var a=message();
        assertThat(sender.send(List.of(a))).containsExactly(new Ticket(a.id(),Outcome.RETRY,null,Failure.TEMPORARY));
        assertThat(requests).isEmpty();
    }

    @Test void missingEnhancedCredentialAndRedirectFollowingClientAreRejected() {
        assertThatThrownBy(()->new ExpoPushSender(http,json,copy,"",Duration.ofSeconds(1),4096,clock)).isInstanceOf(IllegalArgumentException.class);
        when(http.followRedirects()).thenReturn(HttpClient.Redirect.ALWAYS);
        assertThatThrownBy(()->new ExpoPushSender(http,json,copy,ACCESS,Duration.ofSeconds(1),4096,clock)).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining(ACCESS);
    }
}
