package io.sentinelpay.agent.copilot;

/** Provider token counts. Null means the provider did not return that measurement. */
public record ChatUsage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {
  public static ChatUsage unavailable() {
    return new ChatUsage(null, null, null);
  }

  public ChatUsage plus(ChatUsage other) {
    return new ChatUsage(
        add(promptTokens, other.promptTokens),
        add(completionTokens, other.completionTokens),
        add(totalTokens, other.totalTokens));
  }

  private static Integer add(Integer left, Integer right) {
    if (left == null) {
      return right;
    }
    if (right == null) {
      return left;
    }
    return left + right;
  }
}
