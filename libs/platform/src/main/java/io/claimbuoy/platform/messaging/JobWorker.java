package io.claimbuoy.platform.messaging;

public interface JobWorker {

  String queue();

  default boolean isLeased() {
    return false;
  }

  void handle(Event job);
}
