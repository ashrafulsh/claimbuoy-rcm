package io.claimbuoy.x12;

public final class ContentException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public enum Code {
    DELIMITER,
    CHARACTER,
    EMPTY,
    TOO_SHORT,
    TOO_LONG,
    TOO_MANY,
    AMOUNT,
    NUMBER
  }

  private final String field;
  private final Code code;

  public ContentException(String field, Code code) {
    super(field + ": " + code);
    this.field = field;
    this.code = code;
  }

  public String field() {
    return field;
  }

  public Code code() {
    return code;
  }
}
