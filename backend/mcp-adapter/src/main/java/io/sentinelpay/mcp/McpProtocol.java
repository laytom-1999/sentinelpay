package io.sentinelpay.mcp;

import io.modelcontextprotocol.spec.ProtocolVersions;

/** Fixed protocol and SDK contract for the removable read-only adapter. */
public final class McpProtocol {
  public static final String SPECIFICATION_REVISION = ProtocolVersions.MCP_2025_11_25;
  public static final String JAVA_SDK_VERSION = "2.0.0";
  public static final String TRANSPORT = "Streamable HTTP";
  public static final String ENDPOINT = "/mcp";

  private McpProtocol() {}
}
