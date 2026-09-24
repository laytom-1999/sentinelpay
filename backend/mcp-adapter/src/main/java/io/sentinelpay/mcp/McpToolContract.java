package io.sentinelpay.mcp;

import java.util.Map;

record McpToolContract(
    String name, String description, Map<String, Object> inputSchema, Map<String, Object> outputSchema) {}
