# 실시간 일본 만화 번역기 (Android)

## GitHub에서 APK 자동 빌드하는 법
1. 이 폴더 안의 모든 파일(숨김 폴더 `.github` 포함)을 새 GitHub Repository에 업로드합니다.
2. GitHub 상단 **Actions** 탭으로 이동합니다.
3. **Build Android APK** 워크플로우가 완료되면(약 2분 소요), 클릭해서 하단 **Artifacts**에 있는 `manga-translator-apk`를 다운로드합니다.
4. 압축을 풀면 나오는 `app-debug.apk`를 스마트폰에 설치합니다.
5. 앱 실행 후 Google Cloud Translation API 키를 입력하고 시작 버튼을 누릅니다.
   - 플로팅 버튼 **짧게 누르기**: 현재 화면 번역 / 번역 지우기
   - 플로팅 버튼 **길게 누르기**: 번역기 종료
