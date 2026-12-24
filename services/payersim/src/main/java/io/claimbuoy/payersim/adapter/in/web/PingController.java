package io.claimbuoy.payersim.adapter.in.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PingController {

  @GetMapping("/sim/ping")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void ping() {}
}
