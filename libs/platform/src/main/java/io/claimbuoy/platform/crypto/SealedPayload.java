package io.claimbuoy.platform.crypto;

import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class SealedPayload {

  private static final JsonMapper JSON = JsonMapper.shared();

  private final Supplier<DataKey> active;
  private final IntFunction<DataKey> ofVersion;

  SealedPayload(Supplier<DataKey> active, IntFunction<DataKey> ofVersion) {
    this.active = active;
    this.ofVersion = ofVersion;
  }

  public String seal(String eventType, UUID entity, Map<String, ?> clear) {
    return Base64.getEncoder()
        .encodeToString(
            Envelope.seal(active.get(), place(eventType, entity), JSON.writeValueAsBytes(clear)));
  }

  public JsonNode open(String eventType, UUID entity, String sealed) {
    byte[] stored;
    try {
      stored = Base64.getDecoder().decode(sealed);
    } catch (IllegalArgumentException text) {
      throw new UnreadableValue("the payload is not a sealed one");
    }
    return JSON.readTree(Envelope.open(ofVersion, place(eventType, entity), stored));
  }

  private static String place(String eventType, UUID entity) {
    return String.join("|", "event", eventType, "sealed", entity.toString());
  }
}
