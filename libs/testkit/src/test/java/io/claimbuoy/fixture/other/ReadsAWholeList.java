package io.claimbuoy.fixture.other;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class ReadsAWholeList {

  public List<String> names(JdbcClient database) {
    return database.sql("select name from claim").query(String.class).list().stream()
        .map(String::strip)
        .toList();
  }
}
