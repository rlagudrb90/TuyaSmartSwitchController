package com.smartswitch.chargeguard;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Beginner-friendly user guide. */
public class HelpActivity extends Activity {

    private static final String[][] SECTIONS = {
            {"1. 이 앱이 하는 일",
                    "휴대폰 배터리가 정해 둔 % 이상이 되면 스마트 플러그를 꺼서 충전을 멈추고, "
                            + "정해 둔 % 이하로 내려가면 다시 켜서 충전합니다.\n\n"
                            + "과충전 방지 기능이 없는 폰을 항상 충전기에 꽂아 두어도 배터리가 덜 상하게 해 줍니다.\n\n"
                            + "인터넷(클라우드)을 거치지 않고 같은 와이파이 안에서 플러그를 직접 제어합니다."},

            {"2. 준비물",
                    "• Tuya 기반 스마트 플러그 (Smart Life 앱으로 쓰는 제품)\n"
                            + "• 폰과 플러그가 같은 와이파이에 연결되어 있을 것\n"
                            + "• 플러그 정보 3가지: IP 주소, 디바이스 ID, Local key\n"
                            + "• 폰 충전기를 그 플러그에 꽂아 두기"},

            {"3. 플러그 정보 얻기 (처음 한 번)",
                    "■ 디바이스 ID\n"
                            + "Smart Life 앱 → 플러그 선택 → 오른쪽 위 연필(또는 ⋯) → 제품 정보 → '가상 ID'\n\n"
                            + "■ Local key (PC 필요)\n"
                            + "Smart Life 앱에는 표시되지 않아 PC에서 한 번 받아야 합니다.\n"
                            + "① Smart Life 앱 → 나 → ⚙ 설정 → 계정 및 보안 → '사용자 코드' 확인\n"
                            + "② PC에서 프로젝트 폴더의 tools\\tuya_login.py 실행\n"
                            + "③ 사용자 코드 입력 → 화면에 뜬 QR을 Smart Life 앱으로 스캔 → 승인\n"
                            + "④ secrets\\devices.json 파일의 local_key 값(16자)이 Local key 입니다\n\n"
                            + "■ IP 주소\n"
                            + "공유기 관리 페이지의 DHCP(연결된 기기) 목록에서, Smart Life '제품 정보'의 Mac 주소와 "
                            + "같은 줄에 있는 IP (예: 192.168.0.34)\n\n"
                            + "⚠ 플러그를 초기화하거나 Smart Life 앱에서 삭제 후 다시 등록하면 Local key 가 바뀝니다. "
                            + "그때는 Local key 를 다시 받아 입력하세요."},

            {"4. 공유기에서 IP 고정 (중요)",
                    "공유기는 가끔 기기의 IP를 바꿉니다. 플러그 IP가 바뀌면 이 앱이 플러그를 찾지 못합니다.\n\n"
                            + "ipTIME 예시: 관리 페이지 → 내부 네트워크 설정 → DHCP 서버 주소관리 → "
                            + "'사용중인 IP 주소 정보'에서 플러그 줄을 체크 → '+ 등록'\n"
                            + "→ 위쪽 '등록된 주소 관리'에 나타나면 완료.\n\n"
                            + "'등록 주소만 인터넷 허용'은 체크하지 마세요 (다른 기기 인터넷이 끊깁니다)."},

            {"5. 앱 설정 순서",
                    "① 메인 화면에 플러그 IP, 디바이스 ID, Local key 입력\n"
                            + "② 프로토콜 버전: 대부분 3.4. 안 되면 3.3 으로 바꿔 보세요\n"
                            + "③ '이 % 이상이면 끄기' / '이 % 이하이면 켜기': 권장 80 / 40\n"
                            + "④ '주기 점검 간격': 5분 권장\n"
                            + "⑤ '플러그 켜기' / '플러그 끄기' 버튼으로 테스트\n"
                            + "     → 로그에 '수동 켜기 → ON' 이 나오면 성공\n"
                            + "⑥ '저장 후 시작' 누르기\n"
                            + "⑦ '배터리 최적화 해제' 누르고 '허용'\n"
                            + "     → 상단에 '배터리 최적화: 해제됨 ✓' 이 보이면 완료\n\n"
                            + "이후에는 앱을 닫아도 계속 동작하며, 폰을 재부팅해도 자동으로 다시 시작합니다."},

            {"6. 동작 확인 방법",
                    "• 상태 표시줄에 '충전 가드 동작 중' 알림이 항상 떠 있으면 정상입니다.\n"
                            + "• 알림 예: '배터리 85% · 목표 OFF (40~80%) · 플러그 OFF 유지'\n"
                            + "   ⚡ 표시는 지금 충전 중이라는 뜻입니다.\n"
                            + "• 끄기~켜기 % 사이에서는 직전 상태를 유지합니다. "
                            + "(예: 80%에서 끈 뒤 40%가 될 때까지 꺼진 상태 유지)\n"
                            + "• 로그 예:\n"
                            + "   '[battery 80%] 배터리 80% → 플러그 OFF'  = 충전 멈춤\n"
                            + "   '[battery 40%] 배터리 40% → 플러그 ON'  = 충전 시작\n"
                            + "   '통신 실패(1/3)'  = 플러그와 연결 실패 (자동으로 다시 시도)"},

            {"7. 문제 해결",
                    "■ '통신 실패' + Timeout / ConnectException\n"
                            + "→ 폰과 플러그가 같은 와이파이인지, IP가 맞는지, 플러그가 꽂혀 있는지 확인\n\n"
                            + "■ 'HMAC mismatch' (wrong key)\n"
                            + "→ Local key 가 틀렸거나 바뀜. 3번 방법으로 다시 받기. 또는 버전을 3.3 으로 시도\n\n"
                            + "■ 'connection closed by device'\n"
                            + "→ 버전이 틀렸을 수 있음(3.3 ↔ 3.4). 잠시 후 자동 재시도로 해결되기도 함\n\n"
                            + "■ 알림이 사라졌다 / 동작을 안 한다\n"
                            + "→ 앱을 열고 '저장 후 시작'. '배터리 최적화 해제'가 되어 있는지 확인\n\n"
                            + "■ 플러그는 ON 인데 충전이 안 된다\n"
                            + "→ 충전기·케이블 연결 확인 (상단 상태가 '(충전 중)' 으로 바뀌어야 정상)"},

            {"8. 안전 팁",
                    "• Smart Life 앱에서 플러그의 '정전 후 전원 상태'를 '켜짐'으로 해 두면, "
                            + "정전 뒤 플러그가 꺼진 채로 남는 일을 막을 수 있습니다.\n"
                            + "• '중지' 버튼은 플러그 상태를 바꾸지 않습니다. 앱을 그만 쓸 때는 "
                            + "'플러그 켜기'를 눌러 켜 둔 다음 중지하세요.\n"
                            + "• Local key 는 플러그를 조종할 수 있는 비밀번호와 같습니다. 다른 사람에게 알려주지 마세요."},
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, dp(32));
        root.setBackgroundColor(Color.parseColor("#F4F6F8"));

        TextView title = new TextView(this);
        title.setText("사용법");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.parseColor("#111111"));
        title.setPadding(0, 0, 0, dp(12));
        root.addView(title);

        for (String[] s : SECTIONS) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(pad, dp(14), pad, dp(14));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.WHITE);
            bg.setCornerRadius(dp(12));
            card.setBackground(bg);

            TextView h = new TextView(this);
            h.setText(s[0]);
            h.setTextSize(17);
            h.setTypeface(Typeface.DEFAULT_BOLD);
            h.setTextColor(Color.parseColor("#1F7A8C"));
            card.addView(h);

            TextView body = new TextView(this);
            body.setText(s[1]);
            body.setTextSize(15);
            body.setTextColor(Color.parseColor("#222222"));
            body.setLineSpacing(dp(3), 1f);
            body.setPadding(0, dp(8), 0, 0);
            body.setTextIsSelectable(true);
            card.addView(body);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(12);
            root.addView(card, lp);
        }

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.parseColor("#F4F6F8"));
        sv.addView(root);
        setContentView(sv);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
