class Good {

  private final JdbcClient database;
  private final RestClient service;
  private final ClaimRepository claims;

  void goodOneStatement(List<UUID> ids) {
    database.sql("update claim set paid = true where id = any(?)").param(ids).update();
  }

  List<String> goodMappingAfterwards(List<UUID> ids) {
    return claims.findAllById(ids).stream().map(claim -> claim.name()).toList();
  }

  int goodLoopOverOneAnswer(List<UUID> ids) {
    int open = 0;
    for (Claim claim : claims.findAllById(ids)) {
      open += claim.isOpen() ? 1 : 0;
    }
    return open;
  }

  void goodLoopWithoutCalls(List<Claim> all) {
    for (Claim claim : all) {
      claim.close();
    }
    claims.saveAll(all);
  }

  String goodSingleCall(UUID id) {
    return service.get().uri("/claims/{id}", id).retrieve().body(String.class);
  }

  Claim goodWaitForOneRow(UUID id) {
    Claim now;
    do {
      LockSupport.parkNanos(100);
      now = claims.findById(id);
    } while (now.isOpen());
    return now;
  }

  void goodLoopOverChunks(List<UUID> ids) {
    for (List<UUID> chunk : Chunks.of(ids, 500)) {
      database.sql("update claim set paid = true where id = any(?)").param(chunk).update();
    }
  }
}

class GoodStore {

  private final JdbcTemplate database;

  void goodRowsForOneCall(List<UUID> ids) {
    database.batchUpdate("delete from claim where id = ?", ids.stream().map(id -> row(id)).toList());
  }

  private static Object[] row(UUID id) {
    return new Object[] {id};
  }
}
