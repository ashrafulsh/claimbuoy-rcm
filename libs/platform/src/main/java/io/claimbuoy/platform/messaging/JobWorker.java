package io.claimbuoy.platform.messaging;

public interface JobWorker {

  String queue();

  default boolean isLeased() {
    return false;
  }

  default int atOnce() {
    return 1;
  }

  void handle(Event job);
}
