package io.claimbuoy.platform.messaging;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

record RelayDatabase(DriverManagerDataSource source) implements Relay.Connections {

  static RelayDatabase of(String url, String service, String password) {
    Properties limits = new Properties();
    limits.setProperty("connectTimeout", "2");
    limits.setProperty("socketTimeout", "5");
    limits.setProperty("ApplicationName", service + "-relay");
    DriverManagerDataSource source = new DriverManagerDataSource(url, service + "_relay", password);
    source.setConnectionProperties(limits);
    return new RelayDatabase(source);
  }

  @Override
  public Connection open() throws SQLException {
    return source.getConnection();
  }

  TransactionTemplate transaction() {
    DataSourceTransactionManager alone = new DataSourceTransactionManager(source);
    alone.setTransactionSynchronization(DataSourceTransactionManager.SYNCHRONIZATION_NEVER);
    return new TransactionTemplate(alone);
  }

  JdbcClient client() {
    return JdbcClient.create(source);
  }
}
