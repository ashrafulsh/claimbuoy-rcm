package io.claimbuoy.billing.adapter.in.messaging;

import io.claimbuoy.billing.application.PriorAuths;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.PriorAuth.Answer;
import io.claimbuoy.billing.domain.PriorAuth.Ends;
import io.claimbuoy.billing.domain.PriorAuth.Granted;
import io.claimbuoy.billing.domain.PriorAuth.State;
import io.claimbuoy.billing.domain.PriorAuth.Trouble;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class AuthorizationAnswers implements EventReader {

  private record Line(String code, Integer units, LocalDate firstDay, LocalDate lastDay) {

    Granted granted() {
      return new Granted(code, units, firstDay == null ? null : new Days(firstDay, lastDay));
    }
  }

  private record Said(
      UUID authorizationId,
      State state,
      String number,
      String reasonCode,
      Trouble trouble,
      boolean texts,
      List<Line> lines,
      LocalDate firstDay,
      LocalDate lastDay) {

    Answer answer() {
      return new Answer(
          state,
          number,
          reasonCode,
          trouble,
          texts,
          lines.stream().map(Line::granted).toList(),
          new Ends(firstDay, lastDay));
    }
  }

  private final PriorAuths authorizations;

  AuthorizationAnswers(PriorAuths authorizations) {
    this.authorizations = authorizations;
  }

  @Override
  public String name() {
    return "authorizations";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.edi.answer.v1");
  }

  @Override
  public void apply(List<Event> events) {
    List<Map<UUID, Answer>> turns = new ArrayList<>();
    events.stream()
        .filter(event -> event.eventType().equals("AuthorizationAnswered"))
        .map(event -> event.payload(Said.class))
        .forEach(
            said ->
                turns.stream()
                    .filter(turn -> !turn.containsKey(said.authorizationId()))
                    .findFirst()
                    .orElseGet(
                        () -> {
                          turns.add(new HashMap<>());
                          return turns.getLast();
                        })
                    .put(said.authorizationId(), said.answer()));
    turns.forEach(authorizations::answered);
  }
}
