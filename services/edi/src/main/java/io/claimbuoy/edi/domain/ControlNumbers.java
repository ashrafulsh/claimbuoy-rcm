package io.claimbuoy.edi.domain;

public record ControlNumbers(int last, int count) {

  public static final int GREATEST = 999_999_999;

  public int at(int place) {
    int number = last - count + 1 + place;
    return number < 1 ? number + GREATEST : number;
  }
}
