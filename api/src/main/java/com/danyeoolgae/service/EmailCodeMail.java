package com.danyeoolgae.service;

/** M001 인증 메일의 내용. 메일 앱은 style 태그와 flex를 지우는 곳이 많아 표와 인라인 스타일로 그린다. 색은 화면(danyeoolgae-front)과 맞춘다. */
final class EmailCodeMail {
    private EmailCodeMail() {}

    static String text(EmailCodes.Purpose purpose, String code, long minutes) {
        boolean signup = purpose == EmailCodes.Purpose.SIGNUP;
        return "다녀올개! 이메일 인증코드\n\n" + code + "\n\n" + (signup ? "가입" : "비밀번호 변경") + " 화면에 " + minutes + "분 안에 입력해 주세요.\n"
            + ignore(purpose) + " 코드를 다른 사람에게 알려 주지 마세요.";
    }

    private static String ignore(EmailCodes.Purpose purpose) {
        return purpose == EmailCodes.Purpose.SIGNUP ? "가입한 적이 없다면 이 메일을 무시해 주세요."
            : "비밀번호를 바꾸려고 한 적이 없다면 이 메일을 무시해 주세요. 비밀번호는 바뀌지 않아요.";
    }

    static String html(EmailCodes.Purpose purpose, String code, long minutes, String publicUrl) {
        return """
            <!doctype html>
            <html lang="ko">
            <body style="margin:0;padding:0;background:#f6f0fc;">
            <div style="display:none;max-height:0;overflow:hidden;">인증코드 %1$s. %2$d분 안에 입력해 주세요.</div>
            <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="background:#f6f0fc;">
              <tr><td align="center" style="padding:36px 16px;">
                <table role="presentation" width="100%%" cellpadding="0" cellspacing="0" style="max-width:460px;background:#ffffff;border-radius:28px;font-family:-apple-system,'Apple SD Gothic Neo','Malgun Gothic',sans-serif;color:#1e1b22;">
                  <tr><td align="center" style="padding:36px 28px 0;">
                    <img src="%3$s/icon-192.png" width="84" height="84" alt="" style="display:block;border-radius:24px;">
                    <p style="margin:14px 0 0;font-size:22px;font-weight:800;">다녀올개!</p>
                  </td></tr>
                  <tr><td align="center" style="padding:22px 28px 0;">
                    <p style="margin:0;font-size:18px;font-weight:700;">%4$s</p>
                    <p style="margin:8px 0 0;font-size:15px;line-height:1.6;color:#5f596a;">아래 인증코드를 %5$s 화면에 입력해 주세요.</p>
                  </td></tr>
                  <tr><td style="padding:24px 28px 0;">
                    <table role="presentation" width="100%%" cellpadding="0" cellspacing="0"><tr>
                      <td align="center" style="background:#efe4f9;border-radius:20px;padding:22px 8px;font-size:34px;font-weight:800;letter-spacing:8px;">%1$s</td>
                    </tr></table>
                    <p style="margin:12px 0 0;font-size:14px;text-align:center;color:#5f596a;">%2$d분 동안 쓸 수 있어요.</p>
                  </td></tr>
                  <tr><td style="padding:28px 28px 32px;">
                    <p style="margin:0;padding-top:18px;border-top:1px solid #ddd5e6;font-size:13px;line-height:1.7;color:#5f596a;">
                      %6$s 코드를 다른 사람에게 알려 주지 마세요.</p>
                  </td></tr>
                </table>
              </td></tr>
            </table>
            </body>
            </html>
            """.formatted(code, minutes, publicUrl,
                purpose == EmailCodes.Purpose.SIGNUP ? "만나서 반가워요" : "비밀번호를 바꿀까요?",
                purpose == EmailCodes.Purpose.SIGNUP ? "가입" : "비밀번호 변경", ignore(purpose));
    }
}
