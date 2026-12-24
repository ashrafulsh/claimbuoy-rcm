package io.claimbuoy.x12;

import io.xlate.edi.schema.EDISchemaException;
import io.xlate.edi.schema.Schema;
import io.xlate.edi.schema.SchemaFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Optional;

record SchemaPack(String id, String version, String transaction, String gs08, Schema schema) {
  static final SchemaPack CLAIM = load("837P", "837", "005010X222A1");
  static final SchemaPack REMITTANCE = load("835", "835", "005010X221A1");
  static final SchemaPack SYNTAX_ANSWER = load("999", "999", "005010X231A1");
  static final SchemaPack CLAIM_ANSWER = load("277CA", "277", "005010X214");
  private static final SchemaPack EARLIER_SYNTAX_ANSWER =
      new SchemaPack("999", "005010", "999", "005010X231", SYNTAX_ANSWER.schema());
  private static final List<SchemaPack> ALL =
      List.of(CLAIM, REMITTANCE, SYNTAX_ANSWER, EARLIER_SYNTAX_ANSWER, CLAIM_ANSWER);

  static Optional<SchemaPack> find(String transaction, String gs08) {
    return ALL.stream()
        .filter(pack -> pack.transaction.equals(transaction) && pack.gs08.equals(gs08))
        .findFirst();
  }

  private static SchemaPack load(String id, String transaction, String gs08) {
    String path = "/x12/005010/" + id + ".xml";
    try (InputStream in = SchemaPack.class.getResourceAsStream(path)) {
      Schema schema = SchemaFactory.newFactory().createSchema(in);
      return new SchemaPack(id, "005010", transaction, gs08, schema);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (EDISchemaException e) {
      throw new IllegalStateException(path, e);
    }
  }
}
