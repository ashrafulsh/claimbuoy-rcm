package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Person;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface PersonStore {

  UUID add(UUID subject, String username, String name, String email);

  void setRoles(UUID id, Set<String> roles);

  void setPractices(UUID id, boolean all, Set<UUID> practices);

  void deactivate(UUID id);

  Optional<Person> find(UUID id);

  boolean knows(UUID subject);

  List<Person> after(String username, int most);

  void lockAdministrators();

  boolean hasOtherAdministrator(UUID than);
}
