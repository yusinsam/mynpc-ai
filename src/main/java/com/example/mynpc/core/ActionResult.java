package com.example.mynpc.core;
/** alpha1.16 反靜默失敗：失敗一定有代碼+白話訊息，不准無聲 return。 */
public record ActionResult(boolean ok, String code, String userMessage) {
  public static ActionResult success() { return new ActionResult(true, "", ""); }
  public static ActionResult fail(String code, String userMessage) {
    return new ActionResult(false, code, userMessage == null || userMessage.isBlank()
        ? "做不到（" + code + "）" : userMessage);
  }
}
