package com.merqo.integration;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/**
 * Buffers an incoming HTTP request body once so {@link IntegrationAuthFilter} can verify the raw
 * HMAC payload before Spring MVC binds {@code @RequestBody}, enforcing a hard byte cap to protect
 * server memory.
 */
public class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

    /** Maximum accepted integration webhook/query body size (256 KB). */
    public static final int MAX_BODY_BYTES = 256 * 1024;

    private final byte[] cachedBody;

    public CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
        this(request, MAX_BODY_BYTES);
    }

    public CachedBodyHttpServletRequest(HttpServletRequest request, int maxBytes)
            throws IOException {
        super(request);
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxBytes) {
            throw new PayloadTooLargeException(maxBytes);
        }
        this.cachedBody = readBounded(request.getInputStream(), maxBytes);
    }

    private static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        int read;
        while ((read = in.read(chunk)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new PayloadTooLargeException(maxBytes);
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    public String bodyAsString() {
        return new String(cachedBody, StandardCharsets.UTF_8);
    }

    @Override
    public ServletInputStream getInputStream() {
        ByteArrayInputStream byteStream = new ByteArrayInputStream(cachedBody);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return byteStream.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                // Synchronous memory stream does not use async read callbacks.
            }

            @Override
            public int read() {
                return byteStream.read();
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }

    /** Signals that the incoming request body exceeded the allowed byte limit. */
    public static class PayloadTooLargeException extends IOException {

        private static final long serialVersionUID = 1L;

        public PayloadTooLargeException(int maxBytes) {
            super("Request payload exceeds limit of " + maxBytes + " bytes.");
        }
    }
}
