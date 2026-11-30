package com.projectbrain.delivery;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A small stand-in for the GitHub REST and GraphQL API. Tests register canned replies by method and path and read
 * back what was requested.
 */
public final class FakeGitHub implements AutoCloseable {

	public record Request(String method, String path, String body, String authorization) {
	}

	public record Reply(int status, String body) {
	}

	private final HttpServer server;

	private final Map<String, Function<Request, Reply>> routes = new ConcurrentHashMap<>();

	private final List<Request> requests = new CopyOnWriteArrayList<>();

	public FakeGitHub() {
		try {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		server.createContext("/", this::handle);
		server.start();
	}

	public String url() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	public FakeGitHub on(String method, String path, int status, String body) {
		routes.put(method + " " + path, request -> new Reply(status, body));
		return this;
	}

	public FakeGitHub on(String method, String path, Function<Request, Reply> reply) {
		routes.put(method + " " + path, reply);
		return this;
	}

	public List<Request> requests() {
		return List.copyOf(requests);
	}

	public List<Request> requests(String method, String path) {
		return requests.stream().filter(r -> r.method().equals(method) && r.path().equals(path)).toList();
	}

	public void clear() {
		requests.clear();
	}

	private void handle(HttpExchange exchange) throws IOException {
		String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
		String path = exchange.getRequestURI().getRawPath();
		String query = exchange.getRequestURI().getRawQuery();
		if (query != null) {
			path = path + "?" + query;
		}
		Request request = new Request(exchange.getRequestMethod(), path, body,
				exchange.getRequestHeaders().getFirst("Authorization"));
		requests.add(request);
		Function<Request, Reply> route = routes.get(request.method() + " " + path);
		Reply reply = route == null ? new Reply(404, "{\"message\":\"Not Found\"}") : route.apply(request);
		byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().add("Content-Type", "application/json");
		exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
		if (bytes.length > 0) {
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(bytes);
			}
		}
		exchange.close();
	}

	@Override
	public void close() {
		server.stop(0);
	}

}
