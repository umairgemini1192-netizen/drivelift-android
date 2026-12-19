package com.drivelift.app.feature.jarvis.harness;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Minimal standalone loopback TCP server launched in a separate JVM process by
 * [NetworkCallTripwireTest] to simulate an external HTTP/SOCKS proxy outside the test JVM.
 */
public final class ExternalProxyMain {
    private ExternalProxyMain() {}

    public static void main(String[] args) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            System.out.println(server.getLocalPort());
            System.out.flush();
            while (true) {
                try (Socket client = server.accept()) {
                    InputStream in = client.getInputStream();
                    byte[] buf = new byte[1024];
                    if (in.available() > 0) {
                        in.read(buf);
                    }
                    OutputStream out = client.getOutputStream();
                    out.write(
                        ("HTTP/1.1 200 OK\r\n" +
                            "Content-Length: 2\r\n" +
                            "Connection: close\r\n\r\n" +
                            "ok").getBytes("UTF-8")
                    );
                    out.flush();
                } catch (IOException ignored) {
                    // Client disconnected or server closing.
                }
            }
        }
    }
}
