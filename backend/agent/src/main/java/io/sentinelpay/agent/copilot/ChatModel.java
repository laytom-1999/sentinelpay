package io.sentinelpay.agent.copilot;

/**
 * Model adapter port. Spring AI or a vendor SDK can implement it; the offline build ships a
 * deterministic mock so tests never require a real API key or network access.
 */
public interface ChatModel {
  default String providerName() {
    return "offline";
  }

  String modelName();

  ChatResponse respond(ChatRequest request);
}
