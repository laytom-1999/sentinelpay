package io.sentinelpay.payment;

import java.util.Map;
import java.util.TreeMap;

/** Writes flat payload maps as deterministic JSON with sorted keys and escaped strings. */
public final class CanonicalJsonWriter {
  private CanonicalJsonWriter() {}

  public static String write(Map<String, Object> payload) {
    StringBuilder builder = new StringBuilder("{");
    boolean first = true;
    for (Map.Entry<String, Object> entry : new TreeMap<>(payload).entrySet()) {
      if (!first) {
        builder.append(',');
      }
      first = false;
      appendString(builder, entry.getKey());
      builder.append(':');
      appendValue(builder, entry.getValue());
    }
    return builder.append('}').toString();
  }

  private static void appendValue(StringBuilder builder, Object value) {
    if (value == null) {
      builder.append("null");
    } else if (value instanceof Number || value instanceof Boolean) {
      builder.append(value);
    } else {
      appendString(builder, String.valueOf(value));
    }
  }

  private static void appendString(StringBuilder builder, String value) {
    builder.append('"');
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      switch (character) {
        case '"' -> builder.append("\\\"");
        case '\\' -> builder.append("\\\\");
        case '\n' -> builder.append("\\n");
        case '\r' -> builder.append("\\r");
        case '\t' -> builder.append("\\t");
        default -> {
          if (character < 0x20) {
            builder.append(String.format("\\u%04x", (int) character));
          } else {
            builder.append(character);
          }
        }
      }
    }
    builder.append('"');
  }
}
