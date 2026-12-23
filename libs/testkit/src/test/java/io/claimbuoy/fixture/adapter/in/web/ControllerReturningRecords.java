package io.claimbuoy.fixture.adapter.in.web;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ControllerReturningRecords {

  @GetMapping("/names")
  public List<String> names() {
    return List.of();
  }
}
