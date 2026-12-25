package io.claimbuoy.x12;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

final class GuardedInput extends InputStream {
  static final int MOST_BYTES = 50 * 1024 * 1024;
  static final int MOST_SEGMENT = 2000;
  static final int MOST_ELEMENT = 1000;
  private static final int ENVELOPE = 106;
  private static final int[] WIDTHS = {2, 10, 2, 10, 2, 15, 2, 15, 6, 4, 1, 5, 9, 1, 1, 1};
  private static final int REPETITION_AT = 82;
  private static final int VERSION_AT = 84;
  private static final byte[] VERSION = {'0', '0', '5', '0', '1'};
  private static final int USAGE_AT = 102;
  private static final int COMPONENT_AT = 104;

  private final InputStream source;
  private final byte[] envelope = new byte[ENVELOPE];
  private final byte[] one = new byte[1];
  private final byte[] buffer = new byte[1 << 16];
  private int bufferAt;
  private int bufferEnd;
  private int envelopeSent = ENVELOPE;
  private boolean between = true;
  private boolean trailer;
  private int elementMark;
  private int segmentMark;
  private int segmentLength;
  private int elementLength;
  private int tag;
  private int tagLength;
  private long total;
  private int interchanges;
  private Issue violation;
  private Exception failure;
  private boolean ended;

  GuardedInput(InputStream source) {
    this.source = source;
  }

  void rethrow() throws IOException {
    if (failure instanceof IOException broken) {
      throw broken;
    }
    if (failure != null) {
      throw (RuntimeException) failure;
    }
  }

  Issue violation() {
    return violation;
  }

  @Override
  public int read() throws IOException {
    int count = read(one, 0, 1);
    return count < 0 ? -1 : one[0] & 0xff;
  }

  @Override
  public int read(byte[] target, int offset, int length) throws IOException {
    int count = 0;
    while (count < length) {
      int next = next();
      if (next < 0) {
        break;
      }
      target[offset + count] = (byte) next;
      count++;
      if (bufferAt == bufferEnd && envelopeSent == ENVELOPE) {
        break;
      }
    }
    return count == 0 && length > 0 ? -1 : count;
  }

  private int next() throws IOException {
    if (envelopeSent < ENVELOPE) {
      return envelope[envelopeSent++] & 0xff;
    }
    if (ended) {
      return -1;
    }
    if (between) {
      return startInterchange();
    }
    int value = take();
    if (value < 0) {
      return end(null, null);
    }
    if (value == 0) {
      return end(Issue.Type.SYNTAX, "NUL");
    }
    if (value == segmentMark) {
      between = trailer;
      segmentLength = 0;
      elementLength = 0;
      tagLength = 0;
      tag = 0;
      trailer = false;
      return value;
    }
    segmentLength++;
    elementLength = value == elementMark ? 0 : elementLength + 1;
    if (segmentLength > MOST_SEGMENT) {
      return end(Issue.Type.LIMIT_EXCEEDED, "SEGMENT");
    }
    if (elementLength > MOST_ELEMENT) {
      return end(Issue.Type.LIMIT_EXCEEDED, "ELEMENT");
    }
    if (tagLength < 4 && !(tagLength == 0 && value <= ' ')) {
      tag = tag << 8 | value;
      tagLength++;
      if (tagLength == 4) {
        trailer = tag == ('I' << 24 | 'E' << 16 | 'A' << 8 | elementMark);
      }
    }
    return value;
  }

  private int startInterchange() throws IOException {
    int value = take();
    while (value == '\r' || value == '\n' || value == ' ' || value == '\t') {
      value = take();
    }
    if (value < 0) {
      return interchanges == 0 ? end(Issue.Type.ENVELOPE_INVALID, "EMPTY") : end(null, null);
    }
    int length = 0;
    while (value >= 0) {
      envelope[length++] = (byte) value;
      if (length == ENVELOPE) {
        break;
      }
      value = take();
    }
    if (ended) {
      return -1;
    }
    if (length < ENVELOPE || !shape()) {
      return end(Issue.Type.ENVELOPE_INVALID, "SHAPE");
    }
    if (!Arrays.equals(
        envelope, VERSION_AT, VERSION_AT + VERSION.length, VERSION, 0, VERSION.length)) {
      return end(Issue.Type.ENVELOPE_INVALID, "VERSION");
    }
    if (envelope[USAGE_AT] != 'T') {
      return end(
          envelope[USAGE_AT] == 'P' ? Issue.Type.PRODUCTION_FLAG : Issue.Type.ENVELOPE_INVALID,
          "USAGE");
    }
    elementMark = envelope[3] & 0xff;
    segmentMark = envelope[ENVELOPE - 1] & 0xff;
    between = false;
    interchanges++;
    envelopeSent = 1;
    return envelope[0] & 0xff;
  }

  private boolean shape() {
    if (envelope[0] != 'I' || envelope[1] != 'S' || envelope[2] != 'A') {
      return false;
    }
    byte element = envelope[3];
    int at = 3;
    for (int width : WIDTHS) {
      if (envelope[at] != element) {
        return false;
      }
      for (int i = at + 1; i <= at + width; i++) {
        if (envelope[i] == element || envelope[i] < ' ') {
          return false;
        }
      }
      at += width + 1;
    }
    byte repetition = envelope[REPETITION_AT];
    byte component = envelope[COMPONENT_AT];
    byte segment = envelope[ENVELOPE - 1];
    return mark(element)
        && mark(repetition)
        && mark(component)
        && (mark(segment) || segment == '\n')
        && element != repetition
        && element != component
        && element != segment
        && repetition != component
        && repetition != segment
        && component != segment;
  }

  private static boolean mark(byte value) {
    return value > ' ' && value < 127 && !Character.isLetterOrDigit(value);
  }

  private int more() throws IOException {
    try {
      return source.read(buffer);
    } catch (IOException | RuntimeException broken) {
      failure = broken;
      throw broken;
    }
  }

  private int take() throws IOException {
    if (bufferAt == bufferEnd) {
      bufferAt = 0;
      bufferEnd = Math.max(more(), 0);
      if (bufferEnd == 0) {
        return -1;
      }
    }
    if (++total > MOST_BYTES) {
      return end(Issue.Type.LIMIT_EXCEEDED, "FILE");
    }
    return buffer[bufferAt++] & 0xff;
  }

  private int end(Issue.Type type, String detail) {
    ended = true;
    if (type != null && violation == null) {
      violation = new Issue(type, detail, "", 0, 0, "");
    }
    return -1;
  }
}
