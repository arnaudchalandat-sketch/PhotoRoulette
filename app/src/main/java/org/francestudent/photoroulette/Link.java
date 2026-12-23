package org.francestudent.photoroulette;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Live connection to a game (WebSocket, RFC 6455), reopened by itself until close() is called. */
final class Link {
    /** Called from the connection thread. */
    interface Listener {
        void onState(JSONObject state);

        void onLost();

        /** Reaction, nudge, capture or message of the owner: it does not change the game. */
        void onEvent(JSONObject event);

        /** Round trip to the server, in ms. */
        void onLatency(long latency);

        /** The server does not want this player any more: no new attempt. */
        void onClosed(String reason);
    }

    private static final class Refused extends Exception {
        Refused(String reason) {
            super(reason);
        }
    }

    private static final int TEXT = 1;
    private static final int CLOSE = 8;
    private static final int PING = 9;
    private static final int PONG = 10;
    private static final int MAX_MESSAGE = 1_000_000;

    private final String path;
    private final String token;
    private final Listener listener;
    private final Object writing = new Object();
    private final Map<Integer, CompletableFuture<JSONObject>> calls = new ConcurrentHashMap<>();
    private final AtomicInteger number = new AtomicInteger();
    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor();
    private final Thread thread = new Thread(this::run, "game link");
    private volatile boolean active = true;
    private volatile Socket socket;
    private volatile OutputStream output;
    private volatile long pingAt;
    private long retryDelay = 1000;

    Link(String code, String token, Listener listener) {
        this.path = "/games/" + code + "/ws";
        this.token = token;
        this.listener = listener;
    }

    void start() {
        thread.start();
        heartbeat.scheduleWithFixedDelay(() -> {
            try {
                if (output != null) ping();
            } catch (IOException lost) {
                drop();
            }
        }, 20, 20, TimeUnit.SECONDS);
    }

    private void ping() throws IOException {
        pingAt = android.os.SystemClock.elapsedRealtime();
        send(TEXT, "ping".getBytes(StandardCharsets.UTF_8));
    }

    /** Runs an action on the server and waits for its answer. Never on the main thread. */
    void call(String action, JSONObject arguments) throws Exception {
        long limit = System.currentTimeMillis() + 10000;
        while (active && output == null && System.currentTimeMillis() < limit) Thread.sleep(50);
        int n = number.incrementAndGet();
        CompletableFuture<JSONObject> answer = new CompletableFuture<>();
        calls.put(n, answer);
        try {
            JSONObject message = new JSONObject(arguments.toString()).put("n", n).put("do", action);
            send(TEXT, message.toString().getBytes(StandardCharsets.UTF_8));
            String error = answer.get(15, TimeUnit.SECONDS).optString("error");
            if (!error.isEmpty()) throw new Exception(error);
        } catch (ExecutionException | TimeoutException lost) {
            throw new IOException("connection_lost");
        } finally {
            calls.remove(n);
        }
    }

    /** Closing a secure socket uses the network: never on the main thread. */
    void close() {
        active = false;
        heartbeat.shutdownNow();
        new Thread(() -> {
            drop();
            thread.interrupt();
        }).start();
    }

    private void run() {
        while (active) {
            String reason = null;
            try {
                reason = read(open());
            } catch (Refused refused) {
                reason = refused.getMessage();
            } catch (Exception lost) {
                // New attempt below.
            }
            drop();
            if (!active) return;
            if (reason != null) {
                active = false;
                heartbeat.shutdownNow();
                listener.onClosed(reason);
                return;
            }
            listener.onLost();
            try {
                Thread.sleep(retryDelay);
            } catch (InterruptedException closed) {
                return;
            }
            retryDelay = Math.min(retryDelay * 2, 15000);
        }
    }

    private void drop() {
        output = null;
        Socket old = socket;
        socket = null;
        if (old != null) {
            try {
                old.close();
            } catch (IOException ignored) {
            }
        }
        for (CompletableFuture<JSONObject> call : calls.values()) call.completeExceptionally(new IOException("connection_lost"));
    }

    private static Socket reach() throws IOException {
        IOException failure = null;
        for (InetAddress address : InetAddress.getAllByName(GameServer.HOST)) {
            Socket plain = new Socket();
            try {
                plain.connect(new InetSocketAddress(address, 443), 8000);
                return plain;
            } catch (IOException unreachable) {
                plain.close();
                failure = unreachable;
            }
        }
        throw failure == null ? new IOException("connection_lost") : failure;
    }

    private DataInputStream open() throws Exception {
        Socket plain = reach();
        SSLSocket secure;
        try {
            plain.setSoTimeout(45000);
            secure = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(plain, GameServer.HOST, 443, true);
            // A bare socket does not check the name of the server by itself.
            SSLParameters parameters = secure.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            secure.setSSLParameters(parameters);
            secure.startHandshake();
        } catch (Exception error) {
            plain.close();
            throw error;
        }
        socket = secure;
        if (!active) throw new IOException("closed");
        OutputStream stream = secure.getOutputStream();
        stream.write(("GET " + path + " HTTP/1.1\r\nHost: " + GameServer.HOST
                + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: "
                + Crypto.encode(Crypto.random(16)) + "\r\nAuthorization: Bearer " + token
                + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        stream.flush();
        DataInputStream input = new DataInputStream(new BufferedInputStream(secure.getInputStream()));
        String status = line(input);
        int length = 0;
        for (String header = line(input); !header.isEmpty(); header = line(input)) {
            if (header.toLowerCase(java.util.Locale.US).startsWith("content-length:")) {
                length = Integer.parseInt(header.substring(15).trim());
            }
        }
        if (!status.contains(" 101")) {
            byte[] body = new byte[Math.max(0, Math.min(length, 10000))];
            input.readFully(body);
            Matcher error = Pattern.compile("\"error\":\"(player_kicked|player_not_found|game_not_found)\"")
                    .matcher(new String(body, StandardCharsets.UTF_8));
            if (error.find()) throw new Refused(error.group(1));
            throw new IOException(status);
        }
        output = stream;
        return input;
    }

    private static String line(DataInputStream input) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c = input.readUnsignedByte(); c != '\n'; c = input.readUnsignedByte()) {
            if (c != '\r') line.append((char) c);
            if (line.length() > 16000) throw new IOException("header too long");
        }
        return line.toString();
    }

    /** Reads until the end of the connection. Returns the reason when the server excludes this player. */
    private String read(DataInputStream input) throws Exception {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        ping();
        while (true) {
            int first = input.readUnsignedByte();
            long length = input.readUnsignedByte() & 0x7F;
            if (length == 126) length = input.readUnsignedShort();
            else if (length == 127) length = input.readLong();
            if (length < 0 || length + message.size() > MAX_MESSAGE) throw new IOException("message too long");
            byte[] data = new byte[(int) length];
            input.readFully(data);
            GameServer.RECEIVED.addAndGet(length + 2);
            int opcode = first & 0x0F;
            if (opcode == CLOSE) {
                int code = data.length < 2 ? 0 : (data[0] & 0xFF) << 8 | data[1] & 0xFF;
                return code == 4001 ? "player_kicked" : code == 4003 ? "game_over" : null;
            }
            if (opcode == PING) send(PONG, data);
            if (opcode >= CLOSE) continue;
            message.write(data);
            if ((first & 0x80) == 0) continue;
            String text = new String(message.toByteArray(), StandardCharsets.UTF_8);
            message.reset();
            if (text.equals("pong")) {
                listener.onLatency(android.os.SystemClock.elapsedRealtime() - pingAt);
                continue;
            }
            JSONObject json = new JSONObject(text);
            if (json.has("closed")) return json.getString("closed");
            if (json.has("state")) {
                retryDelay = 1000;
                listener.onState(json.getJSONObject("state"));
            } else if (!json.has("n")) {
                listener.onEvent(json);
            } else {
                CompletableFuture<JSONObject> call = calls.get(json.optInt("n"));
                if (call != null) call.complete(json);
            }
        }
    }

    private void send(int opcode, byte[] data) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(data.length + 14);
        frame.write(0x80 | opcode);
        if (data.length < 126) {
            frame.write(0x80 | data.length);
        } else {
            // Our messages are far below 64 KB.
            if (data.length > 65535) throw new IOException("message too long");
            frame.write(0x80 | 126);
            frame.write(data.length >> 8);
            frame.write(data.length);
        }
        byte[] mask = Crypto.random(4);
        frame.write(mask);
        for (int i = 0; i < data.length; i++) frame.write(data[i] ^ mask[i % 4]);
        synchronized (writing) {
            OutputStream stream = output;
            if (stream == null) throw new IOException("connection_lost");
            stream.write(frame.toByteArray());
            stream.flush();
        }
    }
}
