package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.platform.crypto.FieldCipher;
import io.claimbuoy.platform.crypto.SealedColumn;
import io.claimbuoy.platform.crypto.SensitiveStringConverter;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.beans.factory.BeanRegistrar;
import org.springframework.beans.factory.BeanRegistry;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@Import(PersonalData.Columns.class)
class PersonalData {

  static final SealedColumn FIRST_NAME = new SealedColumn("patient", "first_name_enc");
  static final SealedColumn LAST_NAME = new SealedColumn("patient", "last_name_enc");
  static final SealedColumn BIRTH_DATE = new SealedColumn("patient", "birth_date_enc");
  static final SealedColumn ADDRESS = new SealedColumn("patient", "address_enc");
  static final SealedColumn PHONE = new SealedColumn("patient", "phone_enc");
  static final SealedColumn EMAIL = new SealedColumn("patient", "email_enc");
  static final SealedColumn GUARANTOR = new SealedColumn("patient", "guarantor_enc");
  static final SealedColumn REGISTERED_BECAUSE =
      new SealedColumn("patient", "registered_because_enc");
  static final SealedColumn MEMBER_ID = new SealedColumn("coverage", "member_id_enc");
  static final SealedColumn SUBSCRIBER = new SealedColumn("coverage", "subscriber_enc");

  static final SealedColumn CLAIM_CONTENT = new SealedColumn("claim_submission", "content_enc");

  static final class Columns implements BeanRegistrar {

    @Override
    public void register(BeanRegistry registry, Environment environment) {
      Stream.of(
              FIRST_NAME,
              LAST_NAME,
              BIRTH_DATE,
              ADDRESS,
              PHONE,
              EMAIL,
              GUARANTOR,
              REGISTERED_BECAUSE,
              MEMBER_ID,
              SUBSCRIBER,
              CLAIM_CONTENT)
          .forEach(
              column ->
                  registry.registerBean(
                      column.table() + "." + column.column(),
                      SealedColumn.class,
                      bean -> bean.supplier(context -> column)));
    }
  }

  private final FieldCipher cipher;
  private final JsonMapper json;
  private final SensitiveStringConverter bytes = new SensitiveStringConverter();

  PersonalData(FieldCipher cipher, JsonMapper json) {
    this.cipher = cipher;
    this.json = json;
  }

  Patient.Name name(UUID patient, ResultSet row) throws SQLException {
    return new Patient.Name(
        open(FIRST_NAME, patient, row.getBytes("first_name_enc"), String.class),
        open(LAST_NAME, patient, row.getBytes("last_name_enc"), String.class));
  }

  byte[] seal(SealedColumn column, UUID row, Object value) {
    return value == null
        ? null
        : bytes.convertToDatabaseColumn(cipher.seal(column, row, json.writeValueAsString(value)));
  }

  <T> T open(SealedColumn column, UUID row, byte[] stored, Class<T> type) {
    return stored == null
        ? null
        : json.readValue(cipher.open(column, row, bytes.convertToEntityAttribute(stored)), type);
  }
}
