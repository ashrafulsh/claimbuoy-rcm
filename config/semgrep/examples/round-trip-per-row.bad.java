class Bad {

  private final JdbcClient database;
  private final RestClient service;
  private final StringRedisTemplate redis;
  private final KafkaTemplate<String, String> kafka;
  private final RabbitTemplate rabbit;
  private final ClaimRepository claims;

  void badForEachLoop(List<UUID> ids) {
    for (UUID id : ids) {
      database.sql("update claim set paid = true where id = ?").param(id).update();
    }
  }

  void badCountingLoop(List<UUID> ids) {
    for (int at = 0; at < ids.size(); at++) {
      service.get().uri("/claims/{id}", ids.get(at)).retrieve();
    }
  }

  void badWhile(Iterator<String> keys) {
    while (keys.hasNext()) {
      redis.delete(keys.next());
    }
  }

  void badForEachCall(List<String> texts) {
    texts.forEach(text -> kafka.send("topic", text));
  }

  void badForEachBlock(List<String> texts) {
    texts.forEach(
        text -> {
          rabbit.convertAndSend("queue", text);
        });
  }

  List<Claim> badStream(List<UUID> ids) {
    return ids.stream().map(id -> claims.findById(id)).toList();
  }

  boolean badMatch(List<UUID> ids) {
    return ids.stream().anyMatch(id -> claims.existsById(id));
  }

  void badLoopOverAPage(Page<Claim> page) {
    for (Claim claim : page.items()) {
      database.sql("update claim set paid = true where id = ?").param(claim.id()).update();
    }
  }

  void badWaitForEachRow(List<UUID> ids) {
    for (UUID id : ids) {
      do {
        LockSupport.parkNanos(100);
      } while (claims.findById(id).isOpen());
    }
  }

  void badLoopWithoutAPause(List<UUID> ids) {
    int at = 0;
    do {
      claims.deleteById(ids.get(at));
      at++;
    } while (at < ids.size());
  }

  void badLastOfSeveralStatements(List<Claim> all) {
    for (Claim claim : all) {
      claim.close();
      if (claim.isOpen()) {
        claims.save(claim);
      }
    }
  }
}
