package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.edi.domain.Reading.Answer;
import io.claimbuoy.edi.domain.Reading.Interchange;
import io.claimbuoy.edi.domain.Reading.Set;
import io.claimbuoy.x12.Envelope;
import io.claimbuoy.x12.Issue;
import io.claimbuoy.x12.TaOne;
import io.claimbuoy.x12.X12Event;
import io.claimbuoy.x12.X12Event.AckGroup;
import io.claimbuoy.x12.X12Event.AckTransaction;
import io.claimbuoy.x12.X12Event.InterchangeEnd;
import io.claimbuoy.x12.X12Event.InterchangeStart;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import io.claimbuoy.x12.X12Event.TransactionStart;
import io.claimbuoy.x12.X12Reader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class FileReading {

  private static final int MOST_INTERCHANGES = 20;
  private static final int MOST_SETS = 20_000;
  private static final int MOST_ISSUES_OF_A_SET = 20;
  private static final int LONGEST_CODE = 3;
  private static final Pattern SET_CONTROL = Pattern.compile("[A-Za-z0-9._/-]{4,9}");
  private static final Pattern TYPE = Pattern.compile("[0-9]{3}");
  private static final Pattern VERSION = Pattern.compile("[A-Z0-9]{1,12}");

  private static final class Enough extends RuntimeException {
    Enough() {
      super(null, null, false, false);
    }
  }

  private final List<Interchange> interchanges = new ArrayList<>();
  private final List<Answer> answers = new ArrayList<>();
  private final List<Set> sets = new ArrayList<>();
  private final List<String> found = new ArrayList<>();
  private Envelope envelope;
  private TransactionStart open;
  private int allSets;
  private int issues;
  private int answeredSets;
  private boolean unnamed;

  private FileReading() {}

  static Reading of(InputStream content) throws IOException {
    FileReading reading = new FileReading();
    boolean cut = false;
    try {
      new X12Reader().read(content, reading::on);
    } catch (Enough tooMuch) {
      cut = true;
    }
    return new Reading(reading.interchanges, reading.answers, reading.issues, cut);
  }

  private void on(X12Event event) {
    switch (event) {
      case InterchangeStart start -> {
        stopAfter(interchanges.size(), MOST_INTERCHANGES);
        envelope = start.envelope();
        sets.clear();
        unnamed = false;
      }
      case TransactionStart start -> {
        stopAfter(allSets++, MOST_SETS);
        open = start;
        found.clear();
      }
      case Issue issue -> {
        if (issue.type() != Issue.Type.UNMODELLED_SEGMENT) {
          issues++;
        }
        note(issue.type() + " " + issue.detail() + " @" + issue.segment());
      }
      case TransactionEnd end -> {
        Set set =
            new Set(
                open.groupControl(),
                end.type(),
                end.setControl(),
                open.version(),
                end.accepted(),
                found);
        if (canBeNamed(set)) {
          sets.add(set);
        } else {
          unnamed = true;
          issues++;
        }
        open = null;
      }
      case InterchangeEnd end ->
          interchanges.add(
              new Interchange(
                  envelope.senderId(),
                  envelope.receiverId(),
                  envelope.createdAt(),
                  envelope.controlNumber(),
                  envelope.answerRequested(),
                  end.accepted() && !unnamed,
                  sets));
      case TaOne answer ->
          add(
              new Answer(
                  "TA1",
                  answer.controlNumber(),
                  null,
                  null,
                  answer.code(),
                  List.of(answer.note())));
      case AckTransaction answer -> {
        answeredSets++;
        add(
            new Answer(
                "999",
                answer.groupControl(),
                answer.type(),
                answer.setControl(),
                answer.code(),
                answer.issues().stream()
                    .limit(MOST_ISSUES_OF_A_SET)
                    .map(issue -> issue.segment() + " @" + issue.position() + " " + issue.code())
                    .toList()));
      }
      case AckGroup answer -> {
        if (answeredSets == 0) {
          add(
              new Answer(
                  "999", answer.groupControl(), null, null, answer.code(), answer.reasons()));
        }
        answeredSets = 0;
      }
      default -> {}
    }
  }

  private static boolean canBeNamed(Set set) {
    return set.groupControl() > 0
        && TYPE.matcher(set.type()).matches()
        && SET_CONTROL.matcher(set.control()).matches()
        && VERSION.matcher(set.version()).matches();
  }

  private void add(Answer answer) {
    stopAfter(answers.size(), MOST_SETS);
    if (answer.code().length() > LONGEST_CODE) {
      issues++;
      return;
    }
    answers.add(answer);
  }

  private void note(String issue) {
    if (open != null && found.size() < MOST_ISSUES_OF_A_SET) {
      found.add(issue);
    }
  }

  private static void stopAfter(int known, int most) {
    if (known >= most) {
      throw new Enough();
    }
  }
}
