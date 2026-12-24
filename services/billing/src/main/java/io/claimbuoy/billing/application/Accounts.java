package io.claimbuoy.billing.application;

import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

public interface Accounts {

  record NewAccount(
      UUID tenant, String username, String name, String email, String password, Set<String> roles) {

    @Override
    public String toString() {
      return "NewAccount[username=" + username + "]";
    }
  }

  UUID open(NewAccount account, Predicate<UUID> isKnown);

  void changeRoles(UUID subject, Set<String> roles);

  void close(UUID subject);

  void remove(UUID subject);
}
