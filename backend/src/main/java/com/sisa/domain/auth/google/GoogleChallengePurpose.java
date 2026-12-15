package com.sisa.domain.auth.google;

// LINKは将来の用途分離のために予約する。
// 現段階ではLOGINのみを発行する。
public enum GoogleChallengePurpose {
  LOGIN,
  LINK
}
