package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.RemitIssue;
import io.claimbuoy.x12.X12Event;
import io.claimbuoy.x12.X12Event.InterchangeStart;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitHeader;
import io.claimbuoy.x12.X12Event.RemitProviderAdjustments;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import io.claimbuoy.x12.X12Event.TransactionStart;
import io.claimbuoy.x12.X12Reader;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class RemitItems implements AutoCloseable {

  public record SetKey(int interchange, int group, String control) {}

  private final X12Reader.Events events;
  private final Map<SetKey, UUID> accepted;
  private int interchange;
  private int place;
  private UUID set;

  RemitItems(InputStream file, Map<SetKey, UUID> accepted) {
    this.events = new X12Reader().events(file);
    this.accepted = Map.copyOf(accepted);
  }

  public RemitItem next() throws IOException {
    for (X12Event event = events.next(); event != null; event = events.next()) {
      switch (event) {
        case InterchangeStart start -> interchange = start.envelope().controlNumber();
        case TransactionStart start -> {
          set = accepted.get(new SetKey(interchange, start.groupControl(), start.setControl()));
          place += set == null ? 0 : 1;
        }
        case RemitHeader header when set != null -> {
          return new RemitItem.Start(place, set, header);
        }
        case RemitClaim claim when set != null -> {
          return checked(claim);
        }
        case RemitProviderAdjustments given when set != null -> {
          return new RemitItem.Entries(place, given.periodEnd(), given.entries());
        }
        case TransactionEnd end when set != null -> {
          set = null;
          return new RemitItem.End(place);
        }
        default -> {}
      }
    }
    return null;
  }

  private RemitItem checked(RemitClaim claim) {
    List<RemitIssue> issues = RemitCheck.claim(claim);
    return new RemitItem.Claim(
        place, RemitCheck.isTooLong(issues) ? RemitCheck.totalsOf(claim) : claim, issues);
  }

  @Override
  public void close() throws IOException {
    events.close();
  }
}
