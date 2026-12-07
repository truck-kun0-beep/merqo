package com.merqo.common.web;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import com.merqo.common.error.ErrorCodes;

/**
 * Enforces a bounded request body size (1 MB) on non-multipart API endpoints so oversized payloads
 * fail quickly with HTTP 413 instead of buffering endlessly or exhausting memory.
 *
 * <p>Multipart uploads are excluded because Spring's multipart resolver enforces {@code
 * spring.servlet.multipart.max-file-size} / {@code max-request-size} cleanly via {@code
 * MaxUploadSizeExceededException}.
 */
public class RequestSizeLimitFilter extends OncePerRequestFilter {

    /** Maximum non-multipart API request body size (1 MB). */
    public static final int MAX_BODY_BYTES = 1024 * 1024;

    private final ProblemResponseWriter problemWriter;

    public RequestSizeLimitFilter(ProblemResponseWriter problemWriter) {
        this.problemWriter = problemWriter;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/")) {
            filterChain.doFilter(request, response);
            return;
        }

        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            problemWriter.write(
                    request,
                    response,
                    HttpStatus.CONTENT_TOO_LARGE,
                    ErrorCodes.PAYLOAD_TOO_LARGE,
                    "Request payload exceeds the maximum allowed size of 1 MB.");
            return;
        }

        filterChain.doFilter(new BoundedBodyRequestWrapper(request, MAX_BODY_BYTES), response);
    }

    /** Wraps the servlet input stream to reject chunked streams exceeding {@code maxBytes}. */
    private static final class BoundedBodyRequestWrapper extends HttpServletRequestWrapper {

        private final int maxBytes;

        BoundedBodyRequestWrapper(HttpServletRequest request, int maxBytes) {
            super(request);
            this.maxBytes = maxBytes;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            ServletInputStream delegate = super.getInputStream();
            return new ServletInputStream() {
                private long bytesRead = 0;

                @Override
                public boolean isFinished() {
                    return delegate.isFinished();
                }

                @Override
                public boolean isReady() {
                    return delegate.isReady();
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    delegate.setReadListener(readListener);
                }

                @Override
                public int read() throws IOException {
                    int b = delegate.read();
                    if (b != -1) {
                        bytesRead++;
                        if (bytesRead > maxBytes) {
                            throw new PayloadTooLargeException(maxBytes);
                        }
                    }
                    return b;
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    int n = delegate.read(b, off, len);
                    if (n > 0) {
                        bytesRead += n;
                        if (bytesRead > maxBytes) {
                            throw new PayloadTooLargeException(maxBytes);
                        }
                    }
                    return n;
                }
            };
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            return new BufferedReader(
                    new InputStreamReader(
                            getInputStream(),
                            encoding != null ? encoding : StandardCharsets.UTF_8.name()));
        }
    }

    /** Signals a chunked request body exceeded {@link #MAX_BODY_BYTES}. */
    public static class PayloadTooLargeException extends IOException {

        private static final long serialVersionUID = 1L;

        public PayloadTooLargeException(int maxBytes) {
            super("Request payload exceeds limit of " + maxBytes + " bytes.");
        }
    }
}
