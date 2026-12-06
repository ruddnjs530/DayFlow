# DayFlow

DayFlow는 일정, 할 일, 습관, 하루 기록을 한곳에서 관리하는 개인 라이프로그 웹 애플리케이션입니다.

운영 서비스 주소는 [DayFlow 공식 사이트](https://dayflow-dev.duckdns.org)입니다. 소스를 내려받아 직접 실행하는 경우에는 [로컬 실행](#로컬-실행)을 참고하세요.

## 주요 기능

- 회원가입, 로그인, 사용자별 데이터 관리
- 선택한 날짜의 일정, 할 일, 습관 달성률, 하루 기록을 모아 보는 [대시보드](docs/assets/release/dashboard.png)
- 일정과 마감 할 일을 함께 표시하는 [월간 캘린더](docs/assets/release/calendar.png)
- 날짜별 습관 체크와 [주간·월간 달성률](docs/assets/release/habits.png)
- [하루 기록](docs/assets/release/journal.png) 작성과 월별 조회
- Google Calendar 연결, 캘린더별 표시 설정, 일정 양방향 동기화

## 기술 스택

- 백엔드 — Java 21, Spring Boot, Spring Security, Spring Data JPA, Gradle
- 프런트엔드 — React, TypeScript, Vite, TanStack Query, Recharts
- 데이터베이스 — MySQL 8.4, Flyway
- 실행 및 배포 — Docker Compose, Caddy

## 로컬 실행

Windows PowerShell 기준입니다. JDK 21, Node.js 22.18 이상인 22.x 또는 24 이상, Docker Desktop과 Compose가 필요합니다. 저장소 루트에서 실행합니다.

```powershell
.\setup.ps1
.\start.ps1
```

`setup.ps1`은 최초 실행 시 `.env.example`에서 로컬 `.env`를 만들고 MySQL 비밀번호를 생성합니다. 소스를 내려받아 직접 실행한 경우에는 [http://localhost:5173](http://localhost:5173)에서 로컬 DayFlow를 열 수 있습니다. 종료할 때는 `.\stop.ps1`을 실행합니다.

Google Calendar를 연결하려면 자체 Google OAuth 클라이언트를 만들고 로컬 `.env`에 클라이언트 ID, 시크릿, 토큰 암호화 키를 설정합니다. 등록할 OAuth 리디렉션 URI는 `.env.example`에 있습니다.
