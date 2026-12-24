package io.claimbuoy.x12;

@FunctionalInterface
public interface X12Handler {
  void on(X12Event event);
}
