package com.smartcattle.core_service.integration.attachment;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Test-only loopback bridge. Docker's scanner port remains unpublished; no credentials cross this pipe. */
final class AttachmentScannerDockerBridge implements AutoCloseable {
    private final ServerSocket server;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final Set<Process> processes = ConcurrentHashMap.newKeySet();
    private final Set<Thread> handlers = ConcurrentHashMap.newKeySet();
    private final Thread listener;
    private volatile boolean closed;

    AttachmentScannerDockerBridge() throws IOException {
        server = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"));
        listener = Thread.ofVirtual().name("attachment-live-scanner-bridge").start(() -> {
            while (!closed) {
                try {
                    Socket socket = server.accept();
                    if (sockets.size() >= 2) { socket.close(); continue; }
                    sockets.add(socket);
                    Thread handler = Thread.ofVirtual().unstarted(() -> forward(socket));
                    handlers.add(handler); handler.start();
                } catch (IOException failure) { if (!closed) closeQuietly(); }
            }
        });
    }

    int port() { return server.getLocalPort(); }

    private void forward(Socket socket) {
        Process pipe = null;
        Thread writer = null;
        try (socket) {
            socket.setSoTimeout(35_000);
            ProcessBuilder builder = new ProcessBuilder("docker", "exec", "-i",
                    "smartcattle-attachments-a7-clamav-1", "nc", "-w", "30", "127.0.0.1", "3310");
            // Do not leak inherited provider/test credentials to docker CLI children.
            builder.environment().keySet().removeIf(key -> key.startsWith("R2_") || key.startsWith("SPRING_")
                    || key.contains("PASSWORD") || key.contains("SECRET") || key.contains("TOKEN") || key.contains("API_KEY"));
            pipe = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            processes.add(pipe);
            Process connection = pipe;
            writer = Thread.ofVirtual().start(() -> {
                try (var output = connection.getOutputStream()) {
                    var input = socket.getInputStream(); byte[] buffer = new byte[8192]; int count;
                    while ((count = input.read(buffer)) != -1) { output.write(buffer, 0, count); output.flush(); }
                } catch (IOException ignored) { /* Peer cancellation closes the owned pipe below. */ }
            });
            // nc/docker may retain stdin after the daemon reply. clamd's z-protocol is NUL-framed;
            // close the loopback side on that complete reply instead of waiting for CLI stdin EOF.
            var input = pipe.getInputStream(); var output = socket.getOutputStream();
            for (int count = 0; count < 4096; count++) {
                int value = input.read();
                if (value < 0) break;
                output.write(value);
                if (value == 0) { output.flush(); break; }
            }
        } catch (IOException ignored) { /* Scanner adapter must fail closed on transport errors. */ }
        finally {
            if (pipe != null) {
                pipe.destroyForcibly();
                try { pipe.waitFor(5, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                processes.remove(pipe);
            }
            if (writer != null) {
                writer.interrupt();
                try { writer.join(5_000); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            }
            sockets.remove(socket); handlers.remove(Thread.currentThread());
        }
    }

    private void closeQuietly() {
        closed = true;
        try { server.close(); } catch (IOException ignored) { }
        sockets.forEach(socket -> { try { socket.close(); } catch (IOException ignored) { } });
        processes.forEach(process -> process.destroyForcibly());
    }

    @Override public void close() throws InterruptedException {
        closeQuietly();
        listener.join(5_000);
        for (Thread handler : handlers.toArray(Thread[]::new)) handler.join(5_000);
        if (listener.isAlive() || !handlers.isEmpty() || processes.stream().anyMatch(process -> process.isAlive())) {
            throw new IllegalStateException("Owned scanner bridge did not terminate");
        }
    }
}
