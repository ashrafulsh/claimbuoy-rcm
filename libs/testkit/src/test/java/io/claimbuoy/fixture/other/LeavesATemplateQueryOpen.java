package io.claimbuoy.fixture.other;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;

public final class LeavesATemplateQueryOpen {

  public List<String> names(JdbcTemplate database) {
    return database
        .queryForStream("select name from claim", (row, number) -> row.getString(1))
        .toList();
  }
}
