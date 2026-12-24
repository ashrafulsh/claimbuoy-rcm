package io.claimbuoy.billing.adapter.out.jpa;

import io.claimbuoy.billing.application.PersonStore;
import io.claimbuoy.billing.domain.Person;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JpaPersonStore implements PersonStore {

  private static final String PERSON =
      """
      select u.id, u.subject, u.username, u.display_name, u.email, u.status, u.all_practices,
             u.version,
             array(select r.role from user_role r where r.user_id = u.id) as roles,
             array(select p.practice_id from user_practice p where p.user_id = u.id) as practices
        from app_user u
      """;

  private final PersonRepository people;
  private final EntityManager entities;
  private final JdbcClient database;

  JpaPersonStore(PersonRepository people, EntityManager entities, JdbcClient database) {
    this.people = people;
    this.entities = entities;
    this.database = database;
  }

  @Override
  public UUID add(UUID subject, String username, String name, String email) {
    try {
      return people
          .saveAndFlush(new PersonEntity(TenantContext.require(), subject, username, name, email))
          .id();
    } catch (DataIntegrityViolationException refused) {
      if (Problems.violates(refused, "app_user_username_key")) {
        throw Problems.faults(
            "username-taken",
            "This user name is taken.",
            List.of(new Problems.Fault("#/username", "This user name is taken.")));
      }
      throw refused;
    }
  }

  @Override
  public void setRoles(UUID id, Set<String> roles) {
    raiseVersion(id);
    database
        .sql(
            """
            with gone as (
              delete from user_role where user_id = :id and role <> all (:roles)
            )
            insert into user_role (user_id, tenant_id, role)
            select :id, :tenant, wanted.role from unnest(:roles) as wanted(role)
            on conflict do nothing
            """)
        .param("id", id)
        .param("tenant", TenantContext.require().tenant())
        .param("roles", roles.toArray(String[]::new))
        .update();
  }

  @Override
  public void setPractices(UUID id, boolean all, Set<UUID> practices) {
    raiseVersion(id).seeAllPractices(all);
    entities.flush();
    database
        .sql(
            """
            with gone as (
              delete from user_practice where user_id = :id and practice_id <> all (:practices)
            )
            insert into user_practice (user_id, tenant_id, practice_id)
            select :id, :tenant, wanted.practice from unnest(:practices) as wanted(practice)
            on conflict do nothing
            """)
        .param("id", id)
        .param("tenant", TenantContext.require().tenant())
        .param("practices", practices.toArray(UUID[]::new))
        .update();
  }

  @Override
  public void deactivate(UUID id) {
    people.findById(id).orElseThrow(Problems::notFound).deactivate();
    entities.flush();
  }

  @Override
  public Optional<Person> find(UUID id) {
    return database
        .sql(PERSON + " where u.id = :id")
        .param("id", id)
        .query(this::person)
        .optional();
  }

  @Override
  public boolean knows(UUID subject) {
    return people.existsBySubject(subject);
  }

  @Override
  public List<Person> after(String username, int most) {
    return database
        .sql(PERSON + " where u.username > :after order by u.username limit :most")
        .param("after", username)
        .param("most", most)
        .query(this::person)
        .list();
  }

  @Override
  public void lockAdministrators() {
    database
        .sql("select id from tenant_registry where id = :tenant for update")
        .param("tenant", TenantContext.require().tenant())
        .query(UUID.class)
        .single();
  }

  @Override
  public boolean hasOtherAdministrator(UUID than) {
    return database
        .sql(
            """
            select exists (
              select from user_role r join app_user u on u.id = r.user_id
               where r.role = 'TENANT_ADMIN' and u.status = 'ACTIVE' and u.id <> :than)
            """)
        .param("than", than)
        .query(Boolean.class)
        .single();
  }

  private PersonEntity raiseVersion(UUID id) {
    PersonEntity person = people.findById(id).orElseThrow(Problems::notFound);
    entities.lock(person, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    return person;
  }

  private Person person(ResultSet row, int number) throws SQLException {
    return new Person(
        row.getObject("id", UUID.class),
        row.getObject("subject", UUID.class),
        row.getString("username"),
        row.getString("display_name"),
        row.getString("email"),
        Person.Status.valueOf(row.getString("status")),
        Set.of((String[]) row.getArray("roles").getArray()),
        row.getBoolean("all_practices"),
        Set.of((UUID[]) row.getArray("practices").getArray()),
        row.getInt("version"));
  }
}
