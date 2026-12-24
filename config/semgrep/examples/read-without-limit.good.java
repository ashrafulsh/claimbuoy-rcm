class Good {

  private final JdbcClient database;
  private final ClaimRepository claims;

  List<Claim> goodPage(UUID after) {
    return database
        .sql("select id, total from claim where id > ? order by id limit ?")
        .params(after, 25)
        .query(Claim.class)
        .list();
  }

  List<Claim> goodNamedIds(UUID[] ids) {
    return database
        .sql("select id, total from claim where id = any(?)")
        .param(ids)
        .query(Claim.class)
        .list();
  }

  List<UUID> goodAsManyAsWereSent(UUID[] ids) {
    return database
        .sql("insert into claim (id) select id from unnest(?) as id returning id")
        .param(ids)
        .query(UUID.class)
        .list();
  }

  List<Claim> goodPageOfARepository() {
    return claims.findAll(PageRequest.of(0, 25)).getContent();
  }

  long goodSingleValue() {
    return database.sql("select count(*) from claim").query(Long.class).single();
  }
}
