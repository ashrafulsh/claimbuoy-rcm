package io.claimbuoy.edi.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record Findings(
    State state,
    Trouble trouble,
    Long copayCents,
    BigDecimal coinsurance,
    Long deductibleTotalCents,
    Long deductibleLeftCents,
    LocalDate endedOn,
    boolean otherMember,
    List<String> refusals,
    List<Benefit> benefits,
    Words words) {

  public enum State {
    ACTIVE,
    INACTIVE,
    NOT_FOUND,
    REJECTED,
    UNCLEAR,
    FAILED
  }

  public enum Trouble {
    NO_ANSWER,
    NO_PARTNER,
    NOT_WRITABLE
  }

  public record Benefit(
      String kind,
      String covered,
      List<String> serviceTypes,
      String period,
      Long cents,
      BigDecimal share,
      String inNetwork,
      String procedure) {
    public Benefit {
      serviceTypes = List.copyOf(serviceTypes);
    }
  }

  public record Words(String memberId, List<String> texts) {
    public Words {
      texts = List.copyOf(texts);
    }

    @Override
    public String toString() {
      return "Words[" + texts.size() + "]";
    }
  }

  public Findings {
    refusals = List.copyOf(refusals);
    benefits = List.copyOf(benefits);
  }

  public static Findings unclear() {
    return without(State.UNCLEAR, null);
  }

  public static Findings failed(Trouble trouble) {
    return without(State.FAILED, trouble);
  }

  private static Findings without(State state, Trouble trouble) {
    return new Findings(
        state,
        trouble,
        null,
        null,
        null,
        null,
        null,
        false,
        List.of(),
        List.of(),
        new Words("", List.of()));
  }
}
