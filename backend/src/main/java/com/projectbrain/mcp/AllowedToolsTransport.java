package com.projectbrain.mcp;

import java.util.List;

import com.projectbrain.identity.api.AccessTokenResolver.ResolvedToken;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import reactor.core.publisher.Mono;

/**
 * Hides from an agent run's tool list every tool its token does not allow. This only keeps the list short: McpCalls is
 * what refuses the call.
 */
class AllowedToolsTransport implements McpStatelessServerTransport {

	private final McpStatelessServerTransport transport;

	AllowedToolsTransport(McpStatelessServerTransport transport) {
		this.transport = transport;
	}

	@Override
	public void setMcpHandler(McpStatelessServerHandler handler) {
		transport.setMcpHandler(new McpStatelessServerHandler() {

			@Override
			public Mono<McpSchema.JSONRPCResponse> handleRequest(McpTransportContext context,
					McpSchema.JSONRPCRequest request) {
				return handler.handleRequest(context, request).map(response -> allowedOnly(context, response));
			}

			@Override
			public Mono<Void> handleNotification(McpTransportContext context,
					McpSchema.JSONRPCNotification notification) {
				return handler.handleNotification(context, notification);
			}

		});
	}

	@Override
	public Mono<Void> closeGracefully() {
		return transport.closeGracefully();
	}

	@Override
	public List<String> protocolVersions() {
		return transport.protocolVersions();
	}

	private static McpSchema.JSONRPCResponse allowedOnly(McpTransportContext context,
			McpSchema.JSONRPCResponse response) {
		if (context.get(McpServerConfig.TOKEN_KEY) instanceof ResolvedToken token && token.isAgentRun()
				&& response.result() instanceof McpSchema.ListToolsResult list) {
			List<McpSchema.Tool> allowed = list.tools().stream().filter(tool -> token.allows(tool.name())).toList();
			return McpSchema.JSONRPCResponse.result(response.id(),
					new McpSchema.ListToolsResult(allowed, list.nextCursor(), list.meta()));
		}
		return response;
	}

}
