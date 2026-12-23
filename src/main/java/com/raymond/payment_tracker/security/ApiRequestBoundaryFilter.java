package com.raymond.payment_tracker.security;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.charset.Charset;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

public final class ApiRequestBoundaryFilter extends OncePerRequestFilter {

	private static final int MAX_BODY_BYTES = 16 * 1024;
	private static final RequestMatcher API_REQUEST_MATCHER =
        PathPatternRequestMatcher.withDefaults().matcher("/api/**");
	@Override
	protected void doFilterInternal(
			HttpServletRequest request,
			HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		if (!isApiRequest(request)) {
			filterChain.doFilter(request, response);
			return;
		}

		setNoStoreHeaders(response);
		if (!"POST".equalsIgnoreCase(request.getMethod())
				&& !"PATCH".equalsIgnoreCase(request.getMethod())) {
			filterChain.doFilter(request, response);
			return;
		}
		if (isMultipart(request)) {
			filterChain.doFilter(request, response);
			return;
		}

		long contentLength = request.getContentLengthLong();
		if (contentLength > MAX_BODY_BYTES) {
			writeTooLarge(response);
			return;
		}

		byte[] body = readLimitedBody(request);
		if (body == null) {
			writeTooLarge(response);
			return;
		}
		filterChain.doFilter(new CachedBodyRequest(request, body), response);
	}

	private static boolean isMultipart(HttpServletRequest request) {
		String contentType = request.getContentType();
		if (contentType == null) {
			return false;
		}
		int parameterStart = contentType.indexOf(';');
		String mediaType = parameterStart < 0 ? contentType : contentType.substring(0, parameterStart);
		return "multipart/form-data".equalsIgnoreCase(mediaType.trim());
	}

	private static byte[] readLimitedBody(HttpServletRequest request) throws IOException {
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		byte[] buffer = new byte[4096];
		ServletInputStream input = request.getInputStream();
		int bytesRead;
		while ((bytesRead = input.read(buffer, 0,
				Math.min(buffer.length, MAX_BODY_BYTES + 1 - body.size()))) != -1) {
			body.write(buffer, 0, bytesRead);
			if (body.size() > MAX_BODY_BYTES) {
				return null;
			}
		}
		return body.toByteArray();
	}

	public static boolean isApiRequest(HttpServletRequest request) {
		return API_REQUEST_MATCHER.matches(request);
	}

	public static void setNoStoreHeaders(HttpServletResponse response) {
		response.setHeader(HttpHeaders.CACHE_CONTROL, "private, no-store, no-cache, must-revalidate");
		response.setHeader(HttpHeaders.PRAGMA, "no-cache");
		response.setHeader(HttpHeaders.EXPIRES, "0");
		response.setHeader("X-Content-Type-Options", "nosniff");
	}

	public static void writeError(
			HttpServletResponse response,
			HttpStatus status,
			String code,
			String message) throws IOException {
		setNoStoreHeaders(response);
		response.setStatus(status.value());
		response.setContentType("application/json");
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.getWriter().write(
				"{\"code\":\"" + code + "\",\"message\":\"" + message + "\",\"fieldErrors\":{}}");
	}

	private static void writeTooLarge(HttpServletResponse response) throws IOException {
		writeError(response, HttpStatus.PAYLOAD_TOO_LARGE, "request_too_large",
				"Request body exceeds the allowed size.");
	}

	private static final class CachedBodyRequest extends HttpServletRequestWrapper {

		private final byte[] body;

		private CachedBodyRequest(HttpServletRequest request, byte[] body) {
			super(request);
			this.body = body;
		}

		@Override
		public int getContentLength() {
			return body.length;
		}

		@Override
		public long getContentLengthLong() {
			return body.length;
		}

		@Override
		public ServletInputStream getInputStream() {
			ByteArrayInputStream input = new ByteArrayInputStream(body);
			return new ServletInputStream() {
				@Override
				public int read() {
					return input.read();
				}

				@Override
				public boolean isFinished() {
					return input.available() == 0;
				}

				@Override
				public boolean isReady() {
					return true;
				}

				@Override
				public void setReadListener(ReadListener readListener) {
					try {
						if (!isFinished()) {
							readListener.onDataAvailable();
						}
						if (isFinished()) {
							readListener.onAllDataRead();
						}
					}
					catch (IOException exception) {
						readListener.onError(exception);
					}
				}
			};
		}

		@Override
		public BufferedReader getReader() throws IOException {
			String encoding = getCharacterEncoding();
			return new BufferedReader(new InputStreamReader(
					getInputStream(), encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding)));
		}
	}
}
