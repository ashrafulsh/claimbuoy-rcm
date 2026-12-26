package io.claimbuoy.billing.application;

import java.util.List;
import java.util.UUID;

public interface JournalDesk {

  record Answer(boolean allowed, List<String> standing) {}

  Answer mayVoid(UUID encounter);
}
