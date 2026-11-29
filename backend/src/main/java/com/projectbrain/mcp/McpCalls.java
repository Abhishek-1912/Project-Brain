package com.projectbrain.mcp;

import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import com.projectbrain.identity.api.AccessTokenAuthentication;
import com.projectbrain.identity.api.AccessTokenResolver.ResolvedToken;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.mcp.ToolErrors.ToolInputException;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ForbiddenException;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Runs one tool call as the token's user, on whatever thread the SDK chose, and shapes the result. */
@Component
class McpCalls {

	static final String NOT_ALLOWED = "This agent is not allowed to use that tool.";

	private final JsonMapper json;

	private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

	private final OrgTx orgTx;

	private final AuditLog auditLog;

	McpCalls(JsonMapper json, OrgTx orgTx, AuditLog auditLog) {
		this.json = json;
		this.orgTx = orgTx;
		this.auditLog = auditLog;
	}

	CallToolResult run(McpTransportContext context, String tool, Function<ResolvedToken, Object> work) {
		try {
			Object result = asUser(context, token -> {
				if (!token.allows(tool)) {
					recordDenied(token, tool);
					throw new ForbiddenException(NOT_ALLOWED);
				}
				return work.apply(token);
			});
			String text = result instanceof String plain ? plain : json.writeValueAsString(result);
			return CallToolResult.builder().addTextContent(text).isError(false).build();
		}
		catch (RuntimeException ex) {
			return error(ToolErrors.message(ex));
		}
	}

	private void recordDenied(ResolvedToken token, String tool) {
		orgTx.inOrg(token.orgId(), Permission.VIEW, () -> {
			auditLog.record(token.orgId(), "AGENT_TOOL_DENIED", "AI_RUN", token.runId(),
					Map.of("tool", tool, "outcome", "DENIED"));
			return null;
		});
	}

	/** Runs work signed in as the token's user, and lets errors through. */
	<T> T asUser(McpTransportContext context, Function<ResolvedToken, T> work) {
		Object value = context.get(McpServerConfig.TOKEN_KEY);
		if (!(value instanceof ResolvedToken token)) {
			throw new ToolInputException("Sign in with a personal access token.");
		}
		SecurityContext previous = contexts.getContext();
		SecurityContext signedIn = contexts.createEmptyContext();
		signedIn.setAuthentication(new AccessTokenAuthentication(token));
		contexts.setContext(signedIn);
		try {
			return work.apply(token);
		}
		finally {
			contexts.setContext(previous);
		}
	}

	static UUID projectId(Map<String, Object> arguments) {
		return uuid(arguments, "projectId");
	}

	static UUID uuid(Map<String, Object> arguments, String name) {
		Object value = arguments == null ? null : arguments.get(name);
		try {
			return UUID.fromString(String.valueOf(value).strip());
		}
		catch (IllegalArgumentException ex) {
			throw new ToolInputException(name + " must be an id from list_projects.");
		}
	}

	static String text(Map<String, Object> arguments, String name, boolean required) {
		Object value = arguments == null ? null : arguments.get(name);
		if (value == null || String.valueOf(value).isBlank()) {
			if (required) {
				throw new ToolInputException(name + " is required.");
			}
			return null;
		}
		return String.valueOf(value);
	}

	private static CallToolResult error(String message) {
		return CallToolResult.builder().addTextContent(message).isError(true).build();
	}

}
