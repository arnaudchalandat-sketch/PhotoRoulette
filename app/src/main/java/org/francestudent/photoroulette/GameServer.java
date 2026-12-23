package org.francestudent.photoroulette;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

/** Requests to the game server. The live connection is in Link. */
final class GameServer {
    static final String HOST = "photoroulette.photoroulette-jeu.workers.dev";
    /** Accepted by the server for one encrypted photo. */
    static final int MAX_BYTES = 8_000_000;
    /** Bytes received since the last call to flushUsage. */
    static final AtomicLong RECEIVED = new AtomicLong();

    /** The transfer would not finish within its time budget. */
    static final class TooSlow extends Exception {
    }

    private GameServer() {
    }

    static JSONObject request(String method, String path, String token, JSONObject body) throws Exception {
        return request(method, path, token, body == null ? null : body.toString(), new String[0]);
    }

    /** headers: names and values in turn. */
    static JSONObject request(String method, String path, String token, String body, String... headers) throws Exception {
        HttpURLConnection connection = open(method, path, token);
        for (int i = 0; i < headers.length; i += 2) connection.setRequestProperty(headers[i], headers[i + 1]);
        if (body != null) {
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        return new JSONObject(new String(receive(connection, 0), StandardCharsets.UTF_8));
    }

    /** Returns the duration in ms. A budget of 0 means no limit. */
    static long upload(String path, String token, byte[] data, long budget) throws Exception {
        long start = System.currentTimeMillis();
        HttpURLConnection connection = open("PUT", path, token);
        connection.setRequestProperty("Content-Type", "application/octet-stream");
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(data.length);
        if (budget > 0) connection.setReadTimeout((int) budget);
        try {
            try (OutputStream output = connection.getOutputStream()) {
                for (int done = 0; done < data.length; ) {
                    int size = Math.min(16384, data.length - done);
                    output.write(data, done, size);
                    done += size;
                    checkSpeed(start, done, data.length, budget);
                }
            }
            receive(connection, 0);
        } catch (SocketTimeoutException timeout) {
            if (budget > 0) throw new TooSlow();
            throw timeout;
        } catch (TooSlow tooSlow) {
            connection.disconnect();
            throw tooSlow;
        }
        return System.currentTimeMillis() - start;
    }

    static byte[] download(String path, String token, long budget) throws Exception {
        HttpURLConnection connection = open("GET", path, token);
        connection.setRequestProperty("Accept-Encoding", "identity");
        try {
            return receive(connection, budget);
        } catch (TooSlow tooSlow) {
            connection.disconnect();
            throw tooSlow;
        }
    }

    static void copy(InputStream input, OutputStream output) throws Exception {
        byte[] buffer = new byte[16384];
        int read;
        while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
    }

    private static void checkSpeed(long start, long done, long total, long budget) throws TooSlow {
        if (budget <= 0 || done >= total && total > 0) return;
        long elapsed = System.currentTimeMillis() - start;
        if (elapsed > budget || (total > 0 && elapsed > budget / 4 && elapsed * total / Math.max(1, done) > budget)) {
            throw new TooSlow();
        }
    }

    private static HttpURLConnection open(String method, String path, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL("https://" + HOST + path).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        return connection;
    }

    private static byte[] receive(HttpURLConnection connection, long budget) throws Exception {
        long start = System.currentTimeMillis();
        int status = connection.getResponseCode();
        boolean ok = status >= 200 && status < 300;
        long total = connection.getContentLengthLong();
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        try (InputStream input = ok ? connection.getInputStream() : connection.getErrorStream()) {
            byte[] buffer = new byte[16384];
            int read;
            while (input != null && (read = input.read(buffer)) != -1) {
                result.write(buffer, 0, read);
                RECEIVED.addAndGet(read);
                if (ok) checkSpeed(start, result.size(), total, budget);
            }
        }
        if (ok) return result.toByteArray();
        String error = "";
        try {
            error = new JSONObject(new String(result.toByteArray(), StandardCharsets.UTF_8)).optString("error");
        } catch (Exception notJson) {
            // Page produced by Cloudflare itself, for instance once the daily quota is spent.
        }
        throw new Exception(!error.isEmpty() ? error : status == 429 || status >= 500 ? "server_full" : "Erreur HTTP " + status);
    }
}
