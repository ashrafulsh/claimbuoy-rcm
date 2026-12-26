package io.claimbuoy.billing.domain.scrub;

record Seen(ScrubSubject subject, ScrubSubject.Line line, ScrubSubject.Diagnosis diagnosis) {

  Seen with(ScrubSubject.Line one) {
    return new Seen(subject, one, diagnosis);
  }

  Seen with(ScrubSubject.Diagnosis one) {
    return new Seen(subject, line, one);
  }

  boolean has(Field.In where) {
    return switch (where) {
      case CLAIM -> true;
      case LINES -> line != null;
      case DIAGNOSES -> diagnosis != null;
    };
  }
}
