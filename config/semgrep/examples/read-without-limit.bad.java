class Bad {

  private final JdbcClient database;
  private final JdbcTemplate template;
  private final ClaimRepository claims;

  List<Claim> badList() {
    return database.sql("select id, total from claim order by id").query(Claim.class).list();
  }

  List<Claim> badListWithParameters(UUID patient) {
    return database
        .sql("select id, total from claim where patient = ? order by id")
        .param(patient)
        .query(Claim.class)
        .list();
  }

  List<String> badTemplate() {
    return template.queryForList("select number from claim", String.class);
  }

  List<Claim> badRepository() {
    return claims.findAll();
  }
}
