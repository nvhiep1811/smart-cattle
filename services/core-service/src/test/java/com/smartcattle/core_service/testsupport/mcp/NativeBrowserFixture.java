package com.smartcattle.core_service.testsupport.mcp;

import java.net.CookieManager;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;

/** One real loopback source per test case, not per request; keeps browser throttling enabled. */
public final class NativeBrowserFixture implements AutoCloseable {
    private static final AtomicInteger NEXT = new AtomicInteger(2);
    private final InetAddress address = nextAddress();
    private final List<HttpClient> browsers = new ArrayList<>();

    public String remoteAddress() { return address.getHostAddress(); }

    /** The MCP transport owns and closes the client it builds from this builder. */
    public HttpClient.Builder transportBuilder(SSLContext trust) {
        var builder = HttpClient.newBuilder().localAddress(address).followRedirects(HttpClient.Redirect.NEVER);
        return trust == null ? builder : builder.sslContext(trust);
    }

    public HttpClient browser(SSLContext trust, CookieManager cookies) {
        var builder = transportBuilder(trust);
        if (cookies != null) builder.cookieHandler(cookies);
        HttpClient client = builder.build();
        browsers.add(client);
        return client;
    }

    @Override public void close() { browsers.forEach(HttpClient::close); }

    private static InetAddress nextAddress() {
        int value = NEXT.getAndIncrement();
        if (value > 0x00ff_ffff) throw new IllegalStateException("Loopback fixture address space exhausted");
        try {
            return InetAddress.getByAddress(new byte[]{127, (byte) (value >>> 16), (byte) (value >>> 8), (byte) value});
        } catch (UnknownHostException impossible) { throw new IllegalStateException(impossible); }
    }
}
