# Tuya Smart Switch Controller (충전 가드)

과충전 방지 기능이 없는 구형 Android 폰(예: LG V30)을 위해, **Tuya 스마트 플러그**로 충전을 켜고 끄는 앱입니다.
배터리가 설정한 % 이상이면 플러그를 끄고, 이하로 내려가면 다시 켭니다 (기본 40~80%).

- 클라우드 없이 같은 와이파이에서 **로컬로 직접 제어** (Tuya 프로토콜 3.3 / 3.4)
- Tuya IoT 개발자 계정 **불필요** (Smart Life 앱 QR 로그인으로 local key 획득)
- 외부 라이브러리 없음: Python 표준 라이브러리, Android SDK만 사용

## 구성

| 경로 | 설명 |
|---|---|
| `tools/tuya_login.py` | Smart Life 사용자 코드 + QR 로그인으로 기기 목록과 local key를 `secrets/devices.json`에 저장 |
| `tools/tuya_local.py` | PC에서 플러그 버전 감지 / 상태 조회 / 켜기·끄기 |
| `tools/tuya_scan.py` | LAN 브로드캐스트로 Tuya 기기 IP·버전 찾기 (방화벽이 UDP 수신을 허용해야 함) |
| `tools/aes_pure.py` | 순수 Python AES / AES-GCM (NIST 벡터 검증: `tools/test_aes.py`) |
| `android/` | Android 앱 소스와 Gradle 없는 빌드 스크립트 `build.ps1` |

## 빠른 시작

1. **Local key 받기** (PC, Python 3)
   ```powershell
   py tools\tuya_login.py
   ```
   Smart Life 앱 → 나 → ⚙ → 계정 및 보안 → **사용자 코드** 입력 → 뜨는 QR을 앱으로 스캔·승인.
2. **플러그 IP와 버전 확인**
   ```powershell
   py tools\tuya_local.py detect "<기기 이름>" <플러그 IP>
   py tools\tuya_local.py on "<기기 이름>"
   ```
   공유기 DHCP 설정에서 플러그 IP를 고정해 두세요.
3. **앱 빌드** (Android SDK build-tools 36, platform android-34, Android Studio JBR 필요)
   ```powershell
   powershell -ExecutionPolicy Bypass -File android\build.ps1
   adb install -r android\build\ChargeGuard-release.apk
   ```
   처음 빌드할 때 서명 키가 `secrets/release.jks`에 생성됩니다. 이 키를 잃어버리면 업데이트 설치가 안 되니 백업하세요.
4. **앱 설정**: IP, 디바이스 ID, Local key, 버전 입력 → 플러그 켜기/끄기로 테스트 → **저장 후 시작** → **배터리 최적화 해제**.
   자세한 내용은 앱 안의 **사용법** 화면을 참고하세요.

## 보안

`secrets/` 폴더(local key, 로그인 토큰, 서명 키)는 `.gitignore`에 포함되어 있습니다. 절대 커밋하지 마세요.
QR 로그인은 Home Assistant 공식 Tuya 연동과 같은 Tuya device-sharing 방식이며, 승인은 Smart Life 앱의 기기 공유 설정에서 해제할 수 있습니다.
