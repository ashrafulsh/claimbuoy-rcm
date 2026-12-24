package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Connection;
import java.sql.SQLException;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.postgresql.core.BaseConnection;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class DatabaseSettingsIT {

  @Autowired private HikariDataSource pool;
  @Autowired private JdbcClient database;
  @Autowired private EntityManagerFactory entities;

  @Value("${spring.jpa.open-in-view}")
  private boolean openInView;

  @Test
  void aBatchLeavesAsOneStatementAndErrorsCarryNoData() throws SQLException {
    try (Connection connection = pool.getConnection()) {
      BaseConnection driver = connection.unwrap(BaseConnection.class);
      assertThat(driver.getQueryExecutor().isReWriteBatchedInsertsEnabled()).isTrue();
      assertThat(driver.getLogServerErrorDetail()).isFalse();
    }
    assertThat(pool.getMaximumPoolSize()).isEqualTo(10);
    assertThat(pool.getConnectionTimeout()).isEqualTo(2000);
  }

  @ParameterizedTest
  @CsvSource({
    "idle_in_transaction_session_timeout, 1min",
    "transaction_timeout, 15min",
    "lock_timeout, 3s"
  })
  void noTransactionStaysOpenForLong(String setting, String limit) {
    assertThat(database.sql("show " + setting).query(String.class).single()).isEqualTo(limit);
  }

  @Test
  void hibernateWritesInBatchesAndLoadsNothingBehindTheBack() {
    var settings = entities.unwrap(SessionFactoryImplementor.class).getSessionFactoryOptions();

    assertThat(settings.getJdbcBatchSize()).isEqualTo(50);
    assertThat(settings.isOrderInsertsEnabled()).isTrue();
    assertThat(settings.isOrderUpdatesEnabled()).isTrue();
    assertThat(settings.getDefaultBatchFetchSize()).isEqualTo(100);
    assertThat(settings.isFailOnPaginationOverCollectionFetchEnabled()).isTrue();
    assertThat(openInView).isFalse();
  }
}
