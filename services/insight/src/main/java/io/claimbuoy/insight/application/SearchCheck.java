package io.claimbuoy.insight.application;

import io.claimbuoy.platform.slice.SliceEvent;
import io.claimbuoy.platform.slice.SliceMessages;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("slice")
public class SearchCheck {

  private final CheckIndex index;
  private final SliceMessages messages;

  SearchCheck(CheckIndex index, SliceMessages messages) {
    this.index = index;
    this.messages = messages;
  }

  public void run(UUID checkId) {
    index.add(checkId);
    messages.publish(new SliceEvent(SliceEvent.Kind.SEARCH_ANSWERED, checkId));
  }
}
