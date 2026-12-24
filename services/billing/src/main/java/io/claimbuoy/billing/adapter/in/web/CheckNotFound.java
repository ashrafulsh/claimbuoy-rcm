package io.claimbuoy.billing.adapter.in.web;

import java.util.UUID;

final class CheckNotFound extends RuntimeException {

  CheckNotFound(UUID id) {
    super("There is no check " + id + ".");
  }
}
