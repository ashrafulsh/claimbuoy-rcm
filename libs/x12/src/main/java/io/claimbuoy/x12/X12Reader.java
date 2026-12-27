package io.claimbuoy.x12;

import io.claimbuoy.x12.X12Event.GroupEnd;
import io.claimbuoy.x12.X12Event.InterchangeEnd;
import io.claimbuoy.x12.X12Event.InterchangeStart;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import io.claimbuoy.x12.X12Event.TransactionStart;
import io.xlate.edi.stream.EDIInputFactory;
import io.xlate.edi.stream.EDIStreamConstants.Delimiters;
import io.xlate.edi.stream.EDIStreamEvent;
import io.xlate.edi.stream.EDIStreamException;
import io.xlate.edi.stream.EDIStreamReader;
import io.xlate.edi.stream.EDIStreamValidationError;
import io.xlate.edi.stream.Location;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class X12Reader {
  static final int MOST_LINES = 5000;
  static final int MOST_ISSUES = 1000;
  static final int MOST_UNMODELLED = 10_000;
  private static final Set<EDIStreamValidationError> FOREIGN =
      EnumSet.of(
          EDIStreamValidationError.UNEXPECTED_SEGMENT,
          EDIStreamValidationError.SEGMENT_NOT_IN_DEFINED_TRANSACTION_SET,
          EDIStreamValidationError.IMPLEMENTATION_UNUSED_SEGMENT_PRESENT);

  private static final Set<String> OPENING = Set.of("ISA", "GS", "ST");
  private static final Set<String> ENVELOPE = Set.of("ISA", "GS", "ST", "SE", "GE", "IEA", "TA1");

  public void read(InputStream in, X12Handler handler) throws IOException {
    try (Events events = events(in)) {
      for (X12Event event = events.next(); event != null; event = events.next()) {
        handler.on(event);
      }
    }
  }

  public Events events(InputStream in) {
    return new Events(in);
  }

  public static final class Events implements AutoCloseable {
    private final Deque<X12Event> ready = new ArrayDeque<>();
    private final Session session = new Session(ready::add);
    private final GuardedInput guard;
    private EDIStreamReader reader;
    private boolean ended;

    private Events(InputStream in) {
      guard = new GuardedInput(in);
      try {
        reader = EDIInputFactory.newFactory().createEDIStreamReader(guard, "ISO-8859-1");
      } catch (EDIStreamException e) {
        session.broken = true;
      }
    }

    public X12Event next() throws IOException {
      while (ready.isEmpty() && !ended) {
        if (moves()) {
          session.on(reader);
        } else {
          end();
        }
      }
      return ready.poll();
    }

    private boolean moves() {
      try {
        return reader != null && !session.stopped && advance(reader, session);
      } catch (EDIStreamException e) {
        session.broken = true;
        return false;
      }
    }

    private void end() throws IOException {
      ended = true;
      close();
      guard.rethrow();
      if (guard.violation() != null) {
        ready.add(guard.violation());
      }
      session.finish(guard.violation() == null);
    }

    @Override
    public void close() throws IOException {
      if (reader != null) {
        reader.close();
        reader = null;
      }
    }
  }

  private static boolean advance(EDIStreamReader reader, Session session)
      throws EDIStreamException {
    try {
      if (!reader.hasNext()) {
        return false;
      }
      reader.next();
      return true;
    } catch (RuntimeException e) {
      session.broken = true;
      return false;
    }
  }

  private static final class Session {
    private final X12Handler handler;
    private final Deque<String> loops = new ArrayDeque<>();
    private final Set<String> setControls = new HashSet<>();
    private boolean stopped;
    private boolean broken;
    private Segment segment;
    private boolean foreign;
    private boolean opening;
    private boolean openingRefused;
    private boolean interchangeOpen;
    private boolean interchangeGood;
    private int interchangeControl;
    private Segment group;
    private int groupControl;
    private boolean groupGood;
    private boolean transactionAnnounced;
    private boolean transactionOpen;
    private boolean trailerSeen;
    private boolean transactionGood;
    private String type = "";
    private String setControl = "";
    private SchemaPack pack;
    private Assembler assembler;
    private LevelTracker levels;
    private int lines;
    private int issues;
    private int unmodelled;

    Session(X12Handler target) {
      handler =
          event -> {
            target.on(event);
            if (event instanceof Issue found && found.type() != Issue.Type.UNMODELLED_SEGMENT) {
              count(target);
            }
          };
    }

    private void count(X12Handler target) {
      if (++issues == MOST_ISSUES) {
        stopped = true;
        target.on(issue(Issue.Type.LIMIT_EXCEEDED, "ISSUES", ""));
      }
    }

    void on(EDIStreamReader reader) {
      EDIStreamEvent event = reader.getEventType();
      switch (event) {
        case START_LOOP -> loops.push(reader.getReferenceCode());
        case END_LOOP -> loops.poll();
        case START_TRANSACTION -> transactionAnnounced = true;
        case START_SEGMENT -> {
          segment = new Segment(reader.getText(), reader.getLocation().getSegmentPosition());
          opening = OPENING.contains(segment.tag());
        }
        case ELEMENT_DATA -> element(reader);
        case ELEMENT_DATA_ERROR, ELEMENT_OCCURRENCE_ERROR, SEGMENT_ERROR -> error(reader);
        case END_SEGMENT -> endSegment(reader);
        case END_TRANSACTION -> endTransaction();
        case END_GROUP -> endGroup();
        case END_INTERCHANGE -> endInterchange();
        default -> {}
      }
    }

    void finish(boolean announce) {
      if (interchangeOpen) {
        if (announce) {
          handler.on(issue(Issue.Type.INCOMPLETE_INTERCHANGE, broken ? "BROKEN" : "END", ""));
        }
        interchangeGood = false;
        groupGood = false;
        endInterchange();
      } else if (broken && announce) {
        handler.on(issue(Issue.Type.ENVELOPE_INVALID, "BROKEN", ""));
      }
    }

    private void element(EDIStreamReader reader) {
      Location at = reader.getLocation();
      segment.put(
          at.getElementPosition(),
          at.getElementOccurrence(),
          at.getComponentPosition(),
          reader.getText());
    }

    private void error(EDIStreamReader reader) {
      EDIStreamValidationError error = reader.getErrorType();
      Location at = reader.getLocation();
      if (FOREIGN.contains(error)) {
        foreign = true;
        return;
      }
      Issue.Type kind =
          switch (error) {
            case CONTROL_COUNT_DOES_NOT_MATCH_ACTUAL_COUNT, CONTROL_REFERENCE_MISMATCH ->
                Issue.Type.CONTROL_MISMATCH;
            default -> Issue.Type.SYNTAX;
          };
      String reference = reader.getReferenceCode();
      handler.on(
          new Issue(
              kind,
              error.name(),
              reference == null ? "" : reference,
              Math.max(at.getSegmentPosition(), 0),
              Math.max(at.getElementPosition(), 0),
              ""));
      if (opening) {
        openingRefused = true;
      } else {
        reject();
      }
    }

    private void reject() {
      if (transactionOpen) {
        transactionGood = false;
        assembler = null;
      } else if (group != null) {
        groupGood = false;
      } else {
        interchangeGood = false;
      }
    }

    private void endSegment(EDIStreamReader reader) {
      boolean unexpected = foreign;
      boolean refused = openingRefused;
      foreign = false;
      opening = false;
      openingRefused = false;
      try {
        if (!unexpected) {
          accept(reader);
        } else if (known(segment.tag())) {
          handler.on(issue(Issue.Type.SYNTAX, "UNEXPECTED_SEGMENT", loop()));
          refused = true;
        } else {
          unmodelled(reader.getDelimiters());
        }
        if (refused) {
          reject();
        }
      } catch (Segment.ValueException e) {
        handler.on(e.issue());
        reject();
        stopped |= !interchangeOpen;
      }
    }

    private boolean known(String tag) {
      return !transactionOpen
          || trailerSeen
          || ENVELOPE.contains(tag)
          || pack != null && pack.schema().containsSegment(tag);
    }

    private void unmodelled(Map<String, Character> marks) {
      if (unmodelled > MOST_UNMODELLED) {
        return;
      }
      boolean last = unmodelled++ == MOST_UNMODELLED;
      handler.on(
          new Issue(
              Issue.Type.UNMODELLED_SEGMENT,
              last ? "MORE" : segment.tag(),
              loop(),
              segment.position(),
              0,
              last
                  ? ""
                  : segment.raw(
                      marks.get(Delimiters.DATA_ELEMENT),
                      marks.get(Delimiters.COMPONENT_ELEMENT),
                      marks.get(Delimiters.REPETITION))));
    }

    private void accept(EDIStreamReader reader) {
      switch (segment.tag()) {
        case "ISA" -> startInterchange();
        case "TA1" -> handler.on(TaOne.read(segment));
        case "GS" -> {
          groupControl = segment.number(6);
          group = segment;
          groupGood = true;
          setControls.clear();
        }
        case "ST" -> startTransaction(reader);
        case "SE" -> trailerSeen = true;
        case "GE", "IEA" -> {}
        default -> body();
      }
    }

    private void body() {
      if (!transactionOpen || assembler == null) {
        return;
      }
      if (segment.tag().equals("HL") && !levels.accepts(segment)) {
        handler.on(issue(Issue.Type.LEVEL_PARENT_INVALID, "HL", loop()));
        reject();
        return;
      }
      switch (segment.tag()) {
        case "CLM", "CLP", "TRN" -> lines = 0;
        case "SV1", "SVC" -> {
          if (++lines >= MOST_LINES) {
            handler.on(issue(Issue.Type.LIMIT_EXCEEDED, "LINES", loop()));
            reject();
            stopped = true;
            return;
          }
        }
        default -> {}
      }
      assembler.segment(loop(), segment);
    }

    private void startInterchange() {
      Envelope envelope =
          new Envelope(
              segment.text(6).strip(),
              segment.text(8).strip(),
              LocalDateTime.of(segment.shortDate(9), segment.time(10)),
              segment.number(13),
              segment.is(14, "1"));
      interchangeOpen = true;
      interchangeGood = true;
      interchangeControl = envelope.controlNumber();
      loops.clear();
      handler.on(new InterchangeStart(envelope));
    }

    private void startTransaction(EDIStreamReader reader) {
      if (!transactionAnnounced) {
        handler.on(issue(Issue.Type.SYNTAX, "ST", ""));
        reject();
        return;
      }
      transactionAnnounced = false;
      transactionOpen = true;
      trailerSeen = false;
      transactionGood = true;
      loops.clear();
      lines = 0;
      type = segment.text(1);
      setControl = segment.text(2);
      String version = group == null ? "" : group.text(8);
      handler.on(new TransactionStart(group == null ? 0 : groupControl, type, setControl, version));
      pack = SchemaPack.find(type, version).orElse(null);
      if (pack == null) {
        handler.on(issue(Issue.Type.UNSUPPORTED_TRANSACTION, "ST", ""));
        reject();
        return;
      }
      reader.setTransactionSchema(pack.schema());
      levels = new LevelTracker(pack.parentOf());
      assembler =
          switch (pack.id()) {
            case "837P" -> new ClaimAssembler(handler);
            case "835" -> new RemitAssembler(handler);
            case "999" -> new SyntaxAnswerAssembler(handler);
            case "270" -> new EligibilityQuestionAssembler(handler);
            case "271" -> new EligibilityAnswerAssembler(handler);
            case "278" -> new AuthorizationAssembler(handler);
            case "276" -> new StatusQuestionAssembler(handler);
            case "277" ->
                new ClaimAnswerAssembler(
                    (answer, claim, paid) ->
                        handler.on(new X12Event.StatusAnswer(answer, claim, paid)));
            default -> new ClaimAnswerAssembler((answer, claim, paid) -> handler.on(answer));
          };
      if (!setControls.add(setControl)) {
        handler.on(issue(Issue.Type.CONTROL_NUMBER_REPEATED, "ST", ""));
        reject();
      }
      String named = segment.text(3);
      if (!named.isEmpty()
          && SchemaPack.find(type, named).filter(other -> other.id().equals(pack.id())).isEmpty()) {
        handler.on(issue(Issue.Type.CONTROL_MISMATCH, "VERSION", ""));
        reject();
      }
    }

    private void endTransaction() {
      if (assembler != null && transactionGood) {
        try {
          assembler.end();
        } catch (Segment.ValueException e) {
          handler.on(e.issue());
          transactionGood = false;
        }
      }
      assembler = null;
      transactionOpen = false;
      handler.on(new TransactionEnd(type, setControl, transactionGood));
    }

    private void endGroup() {
      if (transactionOpen) {
        transactionGood = false;
        endTransaction();
      }
      if (group != null) {
        handler.on(new GroupEnd(groupControl, groupGood));
        group = null;
      }
    }

    private void endInterchange() {
      endGroup();
      interchangeOpen = false;
      handler.on(new InterchangeEnd(interchangeControl, interchangeGood));
    }

    private String loop() {
      String loop = loops.peek();
      return loop == null ? "" : loop;
    }

    private Issue issue(Issue.Type kind, String detail, String reference) {
      return new Issue(kind, detail, reference, segment == null ? 0 : segment.position(), 0, "");
    }
  }
}
