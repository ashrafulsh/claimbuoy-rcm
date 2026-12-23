package io.claimbuoy.fixture.adapter.out.rabbit;

import com.rabbitmq.client.Channel;
import java.io.IOException;

public final class RefusesWithNack {

  public void refuse(Channel channel, long tag) throws IOException {
    channel.basicNack(tag, false, true);
  }
}
