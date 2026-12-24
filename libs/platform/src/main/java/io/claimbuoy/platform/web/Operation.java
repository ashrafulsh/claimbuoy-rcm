package io.claimbuoy.platform.web;

import java.util.List;

public record Operation(
    String id, String method, String path, String permission, List<String> callers, boolean once) {

  static final String SIGNED_IN = "signed-in";

  public Operation {
    callers = List.copyOf(callers);
    boolean internal = path.startsWith("/internal/");
    if (internal ? callers.isEmpty() || permission != null : permission == null) {
      throw new IllegalStateException(method + " " + path + " does not say who may call it");
    }
  }

  public boolean isInternal() {
    return path.startsWith("/internal/");
  }

  public boolean isForEverybody() {
    return SIGNED_IN.equals(permission);
  }

  boolean isApproval() {
    return permission.endsWith(".approve");
  }
}
