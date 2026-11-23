package com.smartcattle.core_service.integration.push;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.context.MessageSource;

/** Protocol adapter only; runtime wiring remains disabled until installation/delivery integration is verified. */
public final class ExpoPushSender implements PushSender {
    private static final URI SEND=URI.create("https://exp.host/--/api/v2/push/send");
    private static final URI RECEIPTS=URI.create("https://exp.host/--/api/v2/push/getReceipts");
    private final HttpClient http;
    private final ObjectMapper json;
    private final MessageSource copy;
    private final String accessToken;
    private final Duration timeout;
    private final int maxBodyBytes;
    private final Clock clock;
    private final Set<CompletableFuture<HttpResponse<byte[]>>> active=new HashSet<>();
    private boolean closed;

    public ExpoPushSender(HttpClient http, ObjectMapper json, MessageSource copy, String accessToken, Duration timeout, int maxBodyBytes, Clock clock) {
        if(http==null || json==null || copy==null || clock==null || http.followRedirects()!=HttpClient.Redirect.NEVER
                || accessToken==null || accessToken.isEmpty() || accessToken.length()>4096
                || !accessToken.chars().allMatch(c->c>=33&&c<=126)
                || timeout==null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofSeconds(30))>0
                || maxBodyBytes<1 || maxBodyBytes>1048576) throw new IllegalArgumentException("Invalid enhanced push configuration");
        this.http=http;this.copy=copy;this.accessToken=accessToken;this.timeout=timeout;this.maxBodyBytes=maxBodyBytes;this.clock=clock;
        this.json=json.copy().enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY,DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.json.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(16).maxStringLength(4096).maxNumberLength(30).build());
    }

    @Override public List<Ticket> send(List<Message> messages) {
        if(messages==null || messages.size()>100) throw new IllegalArgumentException("Invalid push batch");
        var identities=new HashSet<UUID>();var live=new ArrayList<Message>();var result=new HashMap<UUID,Ticket>();
        var now=clock.instant();
        for(var message:messages) {
            if(message==null || message.id()==null || message.eventId()==null || message.locale()==null || message.expiresAt()==null
                    || !ExpoPushToken.valid(message.token()) || !identities.add(message.id())
                    || message.expiresAt().isAfter(now.plus(Duration.ofDays(1)))) throw new IllegalArgumentException("Invalid push message");
            if(message.expiresAt().getEpochSecond()<=now.getEpochSecond()) result.put(message.id(),ticket(message,Failure.EXPIRED));
            else live.add(message);
        }
        if(!live.isEmpty()) {
            var payload=live.stream().map(message->{
                Locale locale="vi".equals(message.locale().getLanguage())?Locale.forLanguageTag("vi"):Locale.ENGLISH;
                return Map.of("to",message.token(),"title",copy.getMessage("notification.push.title",null,locale),
                        "body",copy.getMessage("notification.push.body",null,locale),"data",Map.of("eventId",message.eventId().toString()),
                        "expiration",message.expiresAt().getEpochSecond(),"sound","default");
            }).toList();
            var exchange=exchange(SEND,payload);
            if(exchange.failure()!=Failure.NONE) for(var message:live)
                result.put(message.id(),new Ticket(message.id(),outcome(exchange),null,exchange.failure()));
            else try {
                JsonNode data=data(exchange.response().body());
                if(!data.isArray() || data.size()!=live.size()) throw invalid();
                var receiptIds=new HashSet<String>();
                for(int i=0;i<live.size();i++) {
                    var node=data.get(i);Failure failure=decode(node);
                    String id=null;
                    if(failure==Failure.NONE) {
                        id=identifier(node.get("id"));
                        if(!receiptIds.add(id)) throw invalid();
                    }
                    var message=live.get(i);result.put(message.id(),new Ticket(message.id(),outcome(failure),id,failure));
                }
            } catch(Exception invalidResponse) {
                for(var message:live) result.put(message.id(),ticket(message,Failure.INVALID_RESPONSE));
            }
        }
        return messages.stream().map(message->result.get(message.id())).toList();
    }

    @Override public Map<String,Receipt> receipts(Set<String> ids) {
        if(ids==null || ids.size()>1000 || ids.stream().anyMatch(id->!validIdentifier(id))) throw new IllegalArgumentException("Invalid receipt batch");
        if(ids.isEmpty()) return Map.of();
        var exchange=exchange(RECEIPTS,Map.of("ids",ids.stream().sorted().toList()));
        if(exchange.failure()!=Failure.NONE) return failedReceipts(ids,exchange.failure(),outcome(exchange));
        try {
            var data=data(exchange.response().body());if(!data.isObject()) throw invalid();
            var result=new HashMap<String,Receipt>();var fields=data.fields();
            while(fields.hasNext()) {
                var field=fields.next();String id=field.getKey();if(!ids.contains(id)) throw invalid();
                Failure failure=decode(field.getValue());result.put(id,new Receipt(id,outcome(failure),failure));
            }
            return Map.copyOf(result); // Missing receipts remain pending; never invent provider acceptance.
        } catch(Exception invalidResponse) { return failedReceipts(ids,Failure.INVALID_RESPONSE); }
    }

    private record Exchange(HttpResponse<byte[]> response,Failure failure) { }
    private Exchange exchange(URI endpoint,Object payload) {
        final HttpRequest request;
        try {
            byte[] body=json.writeValueAsBytes(payload);
            if(body.length>65536) return new Exchange(null,Failure.INVALID_PAYLOAD);
            request=HttpRequest.newBuilder(endpoint).timeout(timeout).header("Authorization","Bearer "+accessToken)
                    .header("Content-Type","application/json").header("Accept","application/json").header("Accept-Encoding","identity")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        } catch(Exception invalidPayload) {return new Exchange(null,Failure.INVALID_PAYLOAD);}
        final CompletableFuture<HttpResponse<byte[]>> pending;
        synchronized(this) {
            if(closed) return new Exchange(null,Failure.TEMPORARY);
            try {
                pending=http.sendAsync(request,info->new BoundedBody(maxBodyBytes,
                        info.headers().firstValueAsLong("Content-Length").orElse(0)>maxBodyBytes));
                active.add(pending);
            } catch(RuntimeException unavailable) {return new Exchange(null,Failure.TEMPORARY);}
        }
        try {
            var response=pending.get(timeout.toNanos(),TimeUnit.NANOSECONDS);int code=response.statusCode();
            Failure failure=code==200?Failure.NONE:code==429||code>=500?Failure.TEMPORARY
                    :code==401||code==403?Failure.UNAUTHORIZED:code>=300&&code<400?Failure.INVALID_RESPONSE:Failure.INVALID_PAYLOAD;
            // Redirects are terminal, not followed with the enhanced bearer credential.
            return new Exchange(response,failure);
        } catch(InterruptedException interrupted) {
            pending.cancel(true);Thread.currentThread().interrupt();return new Exchange(null,Failure.TEMPORARY);
        } catch(TimeoutException timeoutFailure) {
            pending.cancel(true);return new Exchange(null,Failure.TEMPORARY);
        } catch(ExecutionException failure) {
            pending.cancel(true);return new Exchange(null,failure.getCause() instanceof RejectedBody?Failure.INVALID_RESPONSE:Failure.TEMPORARY);
        } catch(RuntimeException unavailable) {pending.cancel(true);return new Exchange(null,Failure.TEMPORARY);}
        finally {synchronized(this){active.remove(pending);}}
    }

    private JsonNode data(byte[] bytes) throws Exception {
        var root=json.readTree(bytes);
        if(root==null || !root.isObject() || root.has("errors") && (!root.get("errors").isArray() || !root.get("errors").isEmpty())) throw invalid();
        var data=root.get("data");if(data==null) throw invalid();return data;
    }
    private static Failure decode(JsonNode node) {
        if(node==null || !node.isObject()) throw invalid();
        String status=node.path("status").asText();if("ok".equals(status)) return Failure.NONE;
        if(!"error".equals(status)) throw invalid();
        return switch(node.path("details").path("error").asText()) {
            case "DeviceNotRegistered" -> Failure.DEVICE_NOT_REGISTERED;
            case "MessageTooBig" -> Failure.MESSAGE_TOO_BIG;
            case "MessageRateExceeded" -> Failure.MESSAGE_RATE_EXCEEDED;
            case "MismatchSenderId","InvalidCredentials" -> Failure.INVALID_CREDENTIALS;
            default -> Failure.INVALID_RESPONSE;
        };
    }
    private static String identifier(JsonNode node) {if(node==null || !node.isTextual() || !validIdentifier(node.asText())) throw invalid();return node.asText();}
    private static boolean validIdentifier(String value) {return value!=null&&!value.isEmpty()&&value.length()<=200&&value.chars().allMatch(c->c>=33&&c<=126);}
    private static IllegalArgumentException invalid() {return new IllegalArgumentException("Invalid Expo response");}
    private static Outcome outcome(Failure failure) {
        return switch(failure) {
            case NONE -> Outcome.ACCEPTED;
            case EXPIRED -> Outcome.EXPIRED;
            case TEMPORARY,MESSAGE_RATE_EXCEEDED,INVALID_RESPONSE -> Outcome.RETRY;
            default -> Outcome.REJECTED;
        };
    }
    private static Outcome outcome(Exchange exchange) {
        if(exchange.response()!=null && exchange.response().statusCode()>=300 && exchange.response().statusCode()<400)
            return Outcome.REJECTED;
        return outcome(exchange.failure());
    }
    private static Ticket ticket(Message message,Failure failure) {return new Ticket(message.id(),outcome(failure),null,failure);}
    private static Map<String,Receipt> failedReceipts(Set<String> ids,Failure failure) {
        return failedReceipts(ids,failure,outcome(failure));
    }
    private static Map<String,Receipt> failedReceipts(Set<String> ids,Failure failure,Outcome outcome) {
        var results=new HashMap<String,Receipt>();for(String id:ids)results.put(id,new Receipt(id,outcome,failure));return Map.copyOf(results);
    }
    @Override public synchronized void close() {if(closed)return;closed=true;active.forEach(p->p.cancel(true));active.clear();}

    private static final class RejectedBody extends RuntimeException { }
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;private final boolean declaredOversize;
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result=new CompletableFuture<>();
        private Flow.Subscription subscription;
        private BoundedBody(int limit,boolean declaredOversize) {this.limit=limit;this.declaredOversize=declaredOversize;}
        @Override public CompletionStage<byte[]> getBody() {return result;}
        @Override public void onSubscribe(Flow.Subscription subscription) {this.subscription=subscription;if(declaredOversize)fail();else subscription.request(1);}
        @Override public void onNext(List<ByteBuffer> items) {
            if(result.isDone())return;
            for(var item:items) {
                if(item.remaining()>limit-bytes.size()){fail();return;}
                byte[] chunk=new byte[item.remaining()];item.get(chunk);bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable failure) {result.completeExceptionally(failure);}
        @Override public void onComplete() {result.complete(bytes.toByteArray());}
        private void fail() {subscription.cancel();result.completeExceptionally(new RejectedBody());}
    }
}
