package io.claimbuoy.x12;

public record Issue(
    Type type, String detail, String reference, int segment, int element, String raw)
    implements X12Event {

  public enum Type {
    LIMIT_EXCEEDED,
    ENVELOPE_INVALID,
    PRODUCTION_FLAG,
    INCOMPLETE_INTERCHANGE,
    CONTROL_MISMATCH,
    CONTROL_NUMBER_REPEATED,
    UNSUPPORTED_TRANSACTION,
    LEVEL_PARENT_INVALID,
    SYNTAX,
    VALUE_INVALID,
    UNMODELLED_SEGMENT
  }

  @Override
  public String toString() {
    return "Issue[" + type + " " + detail + " " + reference + " @" + segment + ":" + element + "]";
  }
}
