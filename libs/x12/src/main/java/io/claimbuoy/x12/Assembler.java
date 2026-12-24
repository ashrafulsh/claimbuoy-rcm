package io.claimbuoy.x12;

interface Assembler {
  void segment(String loop, Segment segment);

  void end();
}
