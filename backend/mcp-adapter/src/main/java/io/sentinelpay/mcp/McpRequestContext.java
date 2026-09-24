package io.sentinelpay.mcp;

/** Trusted values extracted by the HTTP boundary, never from MCP tool arguments. */
public final class McpRequestContext {
  public static final String ACTOR_KEY = "sentinelpay.mcp.actor";
  public static final String TRACE_ID_KEY = "sentinelpay.mcp.traceId";

  private McpRequestContext() {}
}
