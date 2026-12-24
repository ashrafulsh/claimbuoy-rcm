package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.ZoneId;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.transaction.annotation.Transactional;

public class Practices {

  private static final Pattern CODE = Pattern.compile("[A-Z0-9]{2,12}");
  private static final Pattern NPI = Pattern.compile("[0-9]{10}");

  private final PracticeStore store;
  private final ReferenceEvents events;

  public Practices(PracticeStore store, ReferenceEvents events) {
    this.store = store;
    this.events = events;
  }

  @Transactional
  public Practice add(String code, String name, String npi, String timeZone) {
    Faults faults =
        new Faults().matches(code, CODE, "#/code", "Write 2 to 12 capital letters or digits.");
    check(faults, name, npi, timeZone).raise();
    return announced(store.add(code, name, npi, timeZone));
  }

  @Transactional
  public Practice change(
      UUID id, String ifMatch, String name, String npi, String timeZone, Practice.Status status) {
    Practice known = get(id);
    EntityTags.require(ifMatch, known.version());
    check(new Faults(), name, npi, timeZone)
        .unless(status != null, "#/status", "Choose a state.")
        .raise();
    return announced(
        store.save(new Practice(id, known.code(), name, npi, timeZone, status, known.version())));
  }

  private Practice announced(Practice practice) {
    events.changed(practice);
    return practice;
  }

  @Transactional(readOnly = true)
  public Practice get(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  @Transactional(readOnly = true)
  public Page<Practice> page(String cursor, Integer limit) {
    int size = Page.size(limit);
    return Page.of(store.after(Page.after(cursor), size + 1), size, Practice::code);
  }

  private static Faults check(Faults faults, String name, String npi, String timeZone) {
    return faults
        .text(name, "#/name", 1, 120)
        .matches(npi, NPI, "#/npi", "Write the 10 digits of the NPI.")
        .unless(
            timeZone != null && ZoneId.getAvailableZoneIds().contains(timeZone),
            "#/timeZone",
            "Choose a time zone from the list.");
  }
}
