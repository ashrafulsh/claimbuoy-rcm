package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.ProviderStore;
import io.claimbuoy.billing.domain.Provider;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcProviderStore implements ProviderStore {

  private static final String COLUMNS =
      "id, practice_id, npi, first_name, last_name, taxonomy, status, version";

  private final JdbcClient database;

  JdbcProviderStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public Provider add(
      UUID practice, String npi, String firstName, String lastName, String taxonomy) {
    try {
      return database
          .sql(
              """
              insert into provider
                (tenant_id, practice_id, npi, first_name, last_name, taxonomy, created_by)
              values (:tenant, :practice, :npi, :first, :last, :taxonomy, :actor)
              returning\s"""
                  + COLUMNS)
          .param("tenant", TenantContext.require().tenant())
          .param("practice", practice)
          .param("npi", npi)
          .param("first", firstName)
          .param("last", lastName)
          .param("taxonomy", taxonomy)
          .param("actor", TenantContext.require().actor())
          .query(Provider.class)
          .single();
    } catch (DuplicateKeyException taken) {
      throw Problems.faults(
          "npi-taken",
          "This practice has a provider with this NPI.",
          List.of(new Problems.Fault("#/npi", "This practice has a provider with this NPI.")));
    }
  }

  @Override
  public Optional<Provider> find(UUID id) {
    return database
        .sql("select " + COLUMNS + " from provider where id = :id")
        .param("id", id)
        .query(Provider.class)
        .optional();
  }

  @Override
  public Provider save(Provider changed) {
    return database
        .sql(
            """
            update provider
               set first_name = :first, last_name = :last, taxonomy = :taxonomy, status = :status,
                   version = version + 1
             where id = :id and version = :version
            returning\s"""
                + COLUMNS)
        .param("first", changed.firstName())
        .param("last", changed.lastName())
        .param("taxonomy", changed.taxonomy())
        .param("status", changed.status().name())
        .param("id", changed.id())
        .param("version", changed.version())
        .query(Provider.class)
        .optional()
        .orElseThrow(() -> new OptimisticLockingFailureException("the provider was changed"));
  }

  @Override
  public List<Provider> after(String position, UUID practice, String text, int most) {
    return database
        .sql(
            "select "
                + COLUMNS
                + """
                   from provider
                  where (npi || practice_id) collate "C" > :after
                    and (cast(:practice as uuid) is null or practice_id = :practice)
                    and (cast(:text as text) is null or starts_with(npi, :text)
                         or strpos(lower(last_name || ', ' || first_name), lower(:text)) > 0)
                  order by (npi || practice_id) collate "C" limit :most
                """)
        .param("after", position)
        .param("practice", practice)
        .param("text", text)
        .param("most", most)
        .query(Provider.class)
        .list();
  }
}
