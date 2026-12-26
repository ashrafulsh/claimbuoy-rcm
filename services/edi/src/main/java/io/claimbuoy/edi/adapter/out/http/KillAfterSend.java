package io.claimbuoy.edi.adapter.out.http;

import io.claimbuoy.edi.application.Exchange;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Primary
@Profile("drill")
class KillAfterSend implements Exchange {

  private static final Logger LOG = LoggerFactory.getLogger(KillAfterSend.class);
  private static final int KILLED = 137;

  private final HttpExchange exchange;

  KillAfterSend(HttpExchange exchange) {
    this.exchange = exchange;
  }

  @Override
  public Receipt send(
      Line line, String name, String sha256, long size, InputStream content, Duration longest) {
    exchange.send(line, name, sha256, size, content, longest);
    LOG.warn("drill: the partner has the file, and this service stops before it writes that down");
    Runtime.getRuntime().halt(KILLED);
    throw new IllegalStateException("halted");
  }

  @Override
  public boolean mayBeCalled(String address) {
    return exchange.mayBeCalled(address);
  }

  @Override
  public List<Offer> offers(Line line) {
    return exchange.offers(line);
  }

  @Override
  public void reach(Line line, Duration limit) {
    exchange.reach(line, limit);
  }

  @Override
  public <T> T fetch(Line line, String file, Reader<T> reader) {
    return exchange.fetch(line, file, reader);
  }

  @Override
  public void confirm(Line line, String file) {
    exchange.confirm(line, file);
  }

  @Override
  public Receipt standing(Line line, int controlNumber) {
    return exchange.standing(line, controlNumber);
  }

  @Override
  public byte[] ask(Line line, byte[] question, boolean isRepeated) {
    return exchange.ask(line, question, isRepeated);
  }

  @Override
  public byte[] askFhir(Line line, String operation, byte[] question, boolean isRepeated) {
    return exchange.askFhir(line, operation, question, isRepeated);
  }
}
