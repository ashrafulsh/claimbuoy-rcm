package io.claimbuoy.platform.files;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.BufferedReader;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.List;

public final class CsvFile {

  public static final class Unreadable extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final long line;

    Unreadable(long line, String detail) {
      super(detail, null, false, false);
      this.line = line;
    }

    public long line() {
      return line;
    }
  }

  private static final class Limited extends FilterInputStream {
    private long left;

    Limited(InputStream content, long most) {
      super(content);
      this.left = most;
    }

    @Override
    public int read() throws IOException {
      int one = super.read();
      count(one < 0 ? 0 : 1);
      return one;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
      int read = super.read(target, offset, length);
      count(Math.max(read, 0));
      return read;
    }

    private void count(int read) {
      left -= read;
      if (left < 0) {
        throw new Unreadable(1, "The file is too large.");
      }
    }
  }

  private static final int END = -1;
  private static final int NOT_STARTED = -2;
  private static final int MARK = 0xFEFF;
  private static final int LONGEST_FIELD = 2_000;
  private static final int MOST_FIELDS = 20;

  private final Reader text;
  private long line = 1;
  private long start = 1;
  private int next = NOT_STARTED;

  public CsvFile(InputStream content, long mostBytes) {
    this.text =
        new BufferedReader(
            new InputStreamReader(
                new Limited(content, mostBytes),
                UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)),
            1 << 16);
  }

  public long line() {
    return start;
  }

  public List<String> row() {
    if (next == NOT_STARTED) {
      next = read();
      next = next == MARK ? read() : next;
    }
    while (next == '\n' || next == '\r') {
      endLine();
    }
    if (next == END) {
      return null;
    }
    start = line;
    List<String> fields = new ArrayList<>();
    while (true) {
      if (fields.size() == MOST_FIELDS) {
        throw new Unreadable(start, "This line has too many columns.");
      }
      fields.add(next == '"' ? quoted() : plain());
      if (next != ',') {
        break;
      }
      next = read();
    }
    if (next == '\n' || next == '\r') {
      endLine();
    } else if (next != END) {
      throw new Unreadable(line, "There is text after a closing quotation mark.");
    }
    return fields;
  }

  private void endLine() {
    if (next == '\r') {
      next = read();
      if (next != '\n') {
        line++;
        return;
      }
    }
    line++;
    next = read();
  }

  private String plain() {
    StringBuilder field = new StringBuilder();
    while (next != ',' && next != '\n' && next != '\r' && next != END) {
      if (next == '"') {
        throw new Unreadable(
            line, "A quotation mark stands inside a field without quotation marks.");
      }
      add(field);
    }
    return field.toString();
  }

  private String quoted() {
    StringBuilder field = new StringBuilder();
    next = read();
    while (true) {
      if (next == END) {
        throw new Unreadable(start, "A quotation mark is never closed.");
      }
      if (next == '"') {
        next = read();
        if (next != '"') {
          return field.toString();
        }
      } else if (next == '\n') {
        line++;
      }
      add(field);
    }
  }

  private void add(StringBuilder field) {
    if (field.length() == LONGEST_FIELD) {
      throw new Unreadable(line, "A field of this line is too long.");
    }
    field.append((char) next);
    next = read();
  }

  private int read() {
    try {
      return text.read();
    } catch (CharacterCodingException wrong) {
      throw new Unreadable(line, "The file is not a text file in UTF-8.");
    } catch (IOException broken) {
      throw new UncheckedIOException(broken);
    }
  }
}
