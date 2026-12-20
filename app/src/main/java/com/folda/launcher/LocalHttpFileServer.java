package com.folda.launcher;

import android.content.Context;
import android.net.Uri;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lightweight LAN-only HTTP file server for temporary local Wi-Fi sharing.
 * Uses an ephemeral port and a random path token; never connects externally.
 */
public final class LocalHttpFileServer {
    public interface Listener {
        void onServed(int count);
    }

    private final Context context;
    private final List<SafFileHelper.DocEntry> files;
    private final String token;
    private final Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger servedCount = new AtomicInteger(0);
    private ServerSocket serverSocket;
    private ExecutorService pool;
    private int port = 0;

    public LocalHttpFileServer(Context context, List<SafFileHelper.DocEntry> files, Listener listener) {
        this.context = context.getApplicationContext();
        this.files = files;
        this.listener = listener;
        byte[] raw = new byte[6];
        new SecureRandom().nextBytes(raw);
        StringBuilder sb = new StringBuilder();
        for (byte b : raw) sb.append(String.format("%02x", b & 0xff));
        this.token = sb.toString();
    }

    public String start() throws IOException {
        serverSocket = new ServerSocket(0);
        port = serverSocket.getLocalPort();
        running.set(true);
        pool = Executors.newCachedThreadPool();
        pool.execute(() -> {
            while (running.get()) {
                try {
                    Socket client = serverSocket.accept();
                    pool.execute(() -> handleClient(client));
                } catch (IOException ignored) {
                    if (!running.get()) break;
                }
            }
        });
        String ip = findLocalIpv4();
        return "http://" + ip + ":" + port + "/t/" + token + "/";
    }

    public void stop() {
        running.set(false);
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (Exception ignored) {
        }
        if (pool != null) pool.shutdownNow();
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket;
             BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
             OutputStream out = s.getOutputStream()) {
            String line = reader.readLine();
            if (line == null) return;
            String[] parts = line.split(" ");
            if (parts.length < 2 || !"GET".equalsIgnoreCase(parts[0])) {
                sendText(out, "405 Method Not Allowed", "Method Not Allowed");
                return;
            }
            String path = parts[1];
            String base = "/t/" + token + "/";
            if (!path.startsWith(base)) {
                sendText(out, "404 Not Found", "Not Found");
                return;
            }
            String tail = path.substring(base.length());
            if (tail.isEmpty() || "index.html".equals(tail)) {
                sendIndex(out, base);
                return;
            }
            if (tail.startsWith("f/")) {
                int idx = Integer.parseInt(tail.substring(2));
                if (idx >= 0 && idx < files.size()) {
                    sendFile(out, files.get(idx));
                    int count = servedCount.incrementAndGet();
                    if (listener != null) AsyncTaskRunner.runOnMain(() -> listener.onServed(count));
                    return;
                }
            }
            sendText(out, "404 Not Found", "Not Found");
        } catch (Exception ignored) {
        }
    }

    private void sendIndex(OutputStream out, String base) throws IOException {
        StringBuilder html = new StringBuilder();
        html.append("<!doctype html><html><head><meta charset='utf-8'>")
                .append("<meta name='viewport' content='width=device-width,initial-scale=1'>")
                .append("<title>FOLDA Local Share</title>")
                .append("<style>body{font-family:system-ui,sans-serif;background:#0F1115;color:#F3F4F6;margin:0;padding:24px}")
                .append(".card{max-width:560px;margin:auto;background:#16191F;border:1px solid #262B36;border-radius:12px;padding:20px}")
                .append("a{display:flex;justify-content:space-between;color:#F3F4F6;text-decoration:none;padding:12px 10px;border-bottom:1px solid #232833}")
                .append("a:last-child{border-bottom:0}.meta{color:#9CA3AF;font-size:13px}</style></head><body>")
                .append("<div class='card'><h2 style='margin:0 0 12px'>FOLDA Local Share</h2>");
        for (int i = 0; i < files.size(); i++) {
            SafFileHelper.DocEntry f = files.get(i);
            html.append("<a href='").append(base).append("f/").append(i).append("'>")
                    .append("<span>").append(escapeHtml(f.name)).append("</span>")
                    .append("<span class='meta'>").append(escapeHtml(SafFileHelper.formatBytes(f.size))).append("</span>")
                    .append("</a>");
        }
        html.append("</div></body></html>");
        byte[] body = html.toString().getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: text/html; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private void sendFile(OutputStream out, SafFileHelper.DocEntry file) throws IOException {
        String safeName = file.name.replaceAll("[^a-zA-Z0-9._ -]", "_");
        String mime = file.mimeType.isEmpty() ? "application/octet-stream" : file.mimeType;
        StringBuilder header = new StringBuilder();
        header.append("HTTP/1.1 200 OK\r\n")
                .append("Content-Type: ").append(mime).append("\r\n")
                .append("Content-Disposition: attachment; filename=\"").append(safeName).append("\"\r\n");
        if (file.size > 0) {
            header.append("Content-Length: ").append(file.size).append("\r\n");
        }
        header.append("Connection: close\r\n\r\n");
        out.write(header.toString().getBytes(StandardCharsets.US_ASCII));
        try (InputStream in = context.getContentResolver().openInputStream(file.uri)) {
            if (in != null) {
                byte[] buf = new byte[16 * 1024];
                int r;
                while ((r = in.read(buf)) != -1) out.write(buf, 0, r);
            }
        }
        out.flush();
    }

    private void sendText(OutputStream out, String status, String msg) throws IOException {
        byte[] body = msg.getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + status + "\r\nContent-Type: text/plain\r\nContent-Length: "
                + body.length + "\r\nConnection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String findLocalIpv4() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "127.0.0.1";
    }
}
