package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.NewUser;
import io.claimbuoy.billing.adapter.in.web.generated.Role;
import io.claimbuoy.billing.adapter.in.web.generated.RoleBook;
import io.claimbuoy.billing.adapter.in.web.generated.RoleRule;
import io.claimbuoy.billing.adapter.in.web.generated.User;
import io.claimbuoy.billing.adapter.in.web.generated.UserPage;
import io.claimbuoy.billing.adapter.in.web.generated.UserPractices;
import io.claimbuoy.billing.adapter.in.web.generated.UserRoles;
import io.claimbuoy.billing.adapter.in.web.generated.UserStatus;
import io.claimbuoy.billing.adapter.in.web.generated.UsersApi;
import io.claimbuoy.billing.application.People;
import io.claimbuoy.billing.application.People.NewPerson;
import io.claimbuoy.billing.domain.Person;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Permissions;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UserController implements UsersApi {

  private final People people;
  private final RoleBook roleBook;

  UserController(People people, Permissions permissions) {
    this.people = people;
    this.roleBook =
        new RoleBook(
            permissions.roles().stream()
                .filter(role -> !role.equals(Permissions.PLATFORM_ADMIN))
                .map(
                    role -> new RoleRule(Role.fromValue(role), permissions.needsSecondFactor(role)))
                .toList(),
            permissions.neverTogether().stream()
                .filter(pair -> !pair.contains(Permissions.PLATFORM_ADMIN))
                .map(pair -> pair.stream().sorted().map(Role::fromValue).toList())
                .toList());
  }

  @Override
  public ResponseEntity<RoleBook> listRoles() {
    return ResponseEntity.ok(roleBook);
  }

  @Override
  public ResponseEntity<UserPage> listUsers(Integer limit, String cursor) {
    Page<Person> page = people.page(cursor, limit);
    return ResponseEntity.ok(
        new UserPage(page.items().stream().map(UserController::shown).toList()).next(page.next()));
  }

  @Override
  public ResponseEntity<User> addUser(String idempotencyKey, NewUser wanted) {
    return answer(
        HttpStatus.CREATED,
        people.add(
            new NewPerson(
                wanted.getUsername(),
                wanted.getName(),
                wanted.getEmail(),
                wanted.getPassword(),
                names(wanted.getRoles()),
                Boolean.TRUE.equals(wanted.getAllPractices()),
                wanted.getPracticeIds())));
  }

  @Override
  public ResponseEntity<User> getUser(UUID id) {
    return answer(HttpStatus.OK, people.find(id));
  }

  @Override
  public ResponseEntity<User> changeUserRoles(UUID id, UserRoles wanted, String ifMatch) {
    return answer(HttpStatus.OK, people.changeRoles(id, ifMatch, names(wanted.getRoles())));
  }

  @Override
  public ResponseEntity<User> changeUserPractices(UUID id, UserPractices wanted, String ifMatch) {
    return answer(
        HttpStatus.OK,
        people.changePractices(
            id, ifMatch, Boolean.TRUE.equals(wanted.getAllPractices()), wanted.getPracticeIds()));
  }

  @Override
  public ResponseEntity<User> deactivateUser(UUID id) {
    return answer(HttpStatus.OK, people.deactivate(id));
  }

  private static List<String> names(List<Role> roles) {
    return roles == null
        ? null
        : roles.stream().map(role -> role == null ? null : role.getValue()).toList();
  }

  private static ResponseEntity<User> answer(HttpStatus status, Person person) {
    return ResponseEntity.status(status).eTag(EntityTags.of(person.version())).body(shown(person));
  }

  private static User shown(Person person) {
    return new User(
        person.id(),
        person.username(),
        person.name(),
        person.email(),
        UserStatus.valueOf(person.status().name()),
        person.roles().stream().sorted().map(Role::fromValue).toList(),
        person.allPractices(),
        person.practices().stream().sorted().toList(),
        person.version());
  }
}
