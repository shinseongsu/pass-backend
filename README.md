# pass 백엔드

Spring Boot와 Kotlin으로 만든 개인용 모의투자 서비스의 API 서버입니다. 기본 패키지는 `com.pass`입니다.

- 초대받은 사용자가 가입하면 **가상계좌** 세 개(국내 주식·미국 주식·코인)가 열리고, 가상 돈으로 주문·체결·잔고·수익을 연습합니다.
- 주식 시세는 한국투자증권(KIS) 모의투자 API, 코인 시세는 업비트(예비로 빗썸) 공개 시세를 씁니다.
- **실제 증권사·거래소 주문은 없습니다.** 모든 주문은 가상계좌(`*-virtual` 환경)로만 가고, KIS 실투자 주소는 부르지 않습니다. 업비트·빗썸은 키 없는 공개 시세만 읽습니다.
- 서버 `.env`에 넣은 KIS 모의계좌 잔고는 키 주인으로 지정한 사용자만 볼 수 있습니다.

## 아키텍처

![pass 아키텍처](docs/images/architecture.png)

### 관리자

![pass 관리자 아키텍처](docs/images/admin-architecture.png)

## 서버

Gradle 멀티 모듈입니다. 서버(`apps/`)마다 따로 실행하고, 공통 코드는 `libs/`, 바깥 API 연결은 `clients/`에 둡니다. 설계는 `docs/서버구성_아키텍처.md`와 `docs/architecture/`를 따릅니다.

| 서버 | 포트 | 하는 일 |
| --- | --- | --- |
| `gateway` | 8080 · 8180 · 8190 | 입구. 같은 프로그램을 프로필만 바꿔 세 번 띄웁니다: 사용자 API 8080(관리 포트 18090), 실시간 스트림 SSE 8180(`stream`, 18091), 관리자 API 8190(`admin`, 18092). 로그인 확인, 추적 ID, 헤더 정리, 요청 수 제한, 경로 분배, SSE 전달 |
| `auth-server` | 8081 | 가입(초대 목록만)·이메일 확인·로그인·비밀번호 재설정·잠금, 소셜 로그인(카카오·구글·네이버·애플), 운영자 계정(OTP), 탈퇴 |
| `account-server` | 8082 | 계좌 화면 API: 가상계좌 목록·잔고·주문·하루 기록, 계좌 초기화, 실시간 계좌 스트림. 이벤트로 사용자별 조회 사본(Vitess)을 만듦 |
| `market-server` | 8083 | 현재가·호가·실시간 시세(SSE), 시세 출처 고르기와 노출 권한, 시세 상태 |
| `trade-server` | 8084 | 주문 접수·취소·상태, 중복 방지, 결과를 모르는 주문 확인 |
| `broker-kis-server` | 8085 | KIS 연결 전담(모의투자 시세·실시간 시세·잔고 조회). KIS 키는 이 서버만 읽음 |
| `instrument-server` | 8087 | 종목 정보·검색, 거래일·휴장일·장 운영 시간, 환율, 업비트 원화 코인 목록 |
| `risk-server` | 8088 | 주문 전 한도 검사, 긴급 정지 |
| `notification-server` | 8089 | 체결 등 사용자 알림 목록, 운영 알림(Slack, 없으면 로그) |
| `broker-virtual-server` | 8094 | 가상계좌 원장과 가상 체결, 계좌 초기화 |
| `broker-toss-server` | 8095 | 토스증권 조회 전용(현재가). 다른 사용자 노출 기본 꺼짐 |
| `broker-upbit-server` | 8096 | 업비트 공개 시세(현재가·호가·실시간). 주문·출금 API 없음 |
| `broker-bithumb-server` | 8097 | 빗썸 공개 시세(현재가·호가). 주문·출금 API 없음 |
| `broker-fake-server` | 8099 | 개발·테스트 전용 가짜 증권사와 가짜 소셜 로그인. 배포하지 않음 |

| 묶음 | 모듈 |
| --- | --- |
| `clients/` | `client-kis`(KIS 주소·TR·토큰·연속조회), `client-toss`, `client-upbit`, `client-bithumb` |
| `libs/` | `core-enum`(투자 환경·증권사·시장 고정값), `contracts`(서버 사이 요청·응답·이벤트 형식과 예시 JSON), `support-logging`(`.env` 읽기, 추적 ID, JSON 로그와 민감정보 가림), `support-internal-api`(서버 사이 서명·호출 허용표·시간 제한), `support-persistence`(JPA·Flyway·QueryDSL 공통), `support-auth-token`(로그인 토큰 확인), `support-kafka`(아웃박스·중복 거르기·재시도), `support-concurrency`(가상 스레드·코루틴) |
| 그 밖 | `build-logic/`(공통 빌드 설정, 모듈 의존 규칙 검사, 4계층 검사 테스트 생성), `gradle/libs.versions.toml`(라이브러리 버전), `infra/`(로컬 Docker 설정·씨앗 파일) |

Java 25, Kotlin 2.4, Spring Boot 4.2입니다. gateway는 Spring Cloud Gateway(WebFlux), 나머지 서버는 Spring MVC + 가상 스레드입니다. 외부·내부 HTTP 호출은 Spring `RestClient`, DB는 MySQL(account는 Vitess)과 JPA를 쓰고 어려운 조회만 QueryDSL을 씁니다. 서버 사이 이벤트는 Kafka, 아웃박스 전달은 Debezium, 긴 작업은 Temporal을 씁니다.

## 4계층

서버는 모두 4계층입니다. 계층 규칙은 빌드가 만든 ArchUnit 테스트가 검사합니다.

```text
com.pass.<서버>
├── domain          업무 값과 계산. Spring·HTTP·증권사 형식에 의존하지 않음
├── application     업무 순서와 규칙, 바깥과 연결할 포트(인터페이스)
├── infrastructure  포트 구현: DB, 다른 서버 호출, 증권사 연결, 이벤트, 로그
└── presentation    HTTP 요청·응답. infrastructure를 직접 쓰지 않음
```

요청은 `presentation → application → infrastructure` 순서로 처리하고, 각 계층이 `domain`의 모델과 계산 규칙을 씁니다. `domain`은 다른 계층에 의존하지 않습니다. 테스트도 같은 패키지 구조를 따릅니다.

## 요청 흐름

- **조회**: 화면 → gateway(8080) → account-server `GET /api/v1/accounts/balance` → (서명된 내부 호출) broker-virtual-server. 지금은 broker-virtual 값을 내주면서 조회 사본과 비교해 차이를 로그로 남깁니다(`pass.account.read-mode: COMPARE`).
- **주문**: 화면 → gateway → trade-server `POST /api/v1/orders` → risk-server(한도 검사) → broker-virtual-server(주문 접수, 돈·수량 잡기). market-server가 Kafka로 보내는 시세(`market.quote`)에 맞춰 broker-virtual이 체결하고, 체결은 아웃박스 → Debezium → Kafka로 trade·account·notification에 전달됩니다.
- **시세**: market-server가 출처 서버(broker-kis·broker-upbit 등)에서 받아 화면에는 SSE(`/api/v1/market/stream`)로 나눠 줍니다.

한 요청이 지나간 모든 서버 로그에 같은 `traceId`가 남습니다. 뒤쪽 서버는 gateway가 서명한 요청만 받으므로 직접 부르면 401입니다.

화면용 주소(gateway 기준): `/api/v1/auth/**`, `/api/v1/me`, `/api/v1/instruments/**`, `/api/v1/calendar/**`, `/api/v1/fx/**`, `/api/v1/accounts/**`, `/api/v1/orders/**`, `/api/v1/risk/**`, `/api/v1/market/**`, `/api/v1/notifications`, 관리자 화면 `/admin/v1/auth/**`, 키 주인 전용 `/api/account`.

## 가상계좌와 주문 규칙

| 항목 | 국내 주식 | 미국 주식 | 코인 |
| --- | --- | --- | --- |
| 환경 | `kr-virtual` | `us-virtual` | `crypto-virtual` |
| 시작 금액 | 1,000만 원 | 1만 달러 | 1,000만 원 |
| 수수료 | 0.0140527% | 0.2% | 0.05% (사고팔 때 모두) |
| 매도 세금 | 0.20% (ETF·ETN 0%) | SEC 수수료 0.00206% | 없음 |
| 체결 시세 | KIS 모의투자 시세 | KIS 모의투자 시세 | 업비트 시세 |
| 수량 | 주 단위 | 주 단위 | 소수 8자리, 최소 주문 5,000원 |

- 주문 방식은 지정가·시장가입니다(코인 시장가 매수는 금액으로). 기다리는 주문은 취소할 수 있고 정정은 없습니다. 돈은 체결 즉시 반영합니다.
- 주식 미체결 주문은 장이 끝나면 정리하고, 코인은 24시간 열려 있습니다.
- risk-server가 주문마다 환경, 긴급 정지, 장 시간, 시세 신선도, 가격 괴리, 1회 금액·수량, 하루 횟수·매수 금액을 검사합니다.
- **계좌 초기화**: `POST /api/v1/accounts/{accountId}/reset`. 시장별로 하루 1번, 주식은 장이 닫혔을 때만(로컬 설정은 장 확인을 끔), 기다리는 주문을 모두 취소하고 새 회차 계좌를 시작 금액으로 엽니다. 지난 회차 기록은 남습니다.
- 요율·시작 금액은 `broker-virtual-server`의 `application.yaml`(`pass.broker-virtual.*`) 설정입니다.

## 시세 출처와 노출

| 출처 | 쓰는 곳 | 다른 사용자에게 보여 주기 |
| --- | --- | --- |
| KIS 모의투자 | 주식 시세·실시간, 가상 체결·평가 | 기본 꺼짐(재배포 가능 여부 확인 전) |
| 토스증권 | 현재가 조회 전용, 예비 출처(설정에서 꺼 둠) | 기본 꺼짐(약관상 제3자 제공 금지) |
| 업비트 | 코인 현재가·호가·실시간, 코인 가상 체결·평가 | 기본 꺼짐(Open API 이용약관 제5조) |
| 빗썸 | 업비트 예비 출처(현재가·호가) | 기본 꺼짐(API 이용약관 제6조) |

KIS·업비트 시세는 가상계좌 주인 본인의 체결·평가 계산에 씁니다. 시세 자체를 화면에 보여 주는 것은 출처별 market-server 설정 `pass.market.sources.<출처>`의 `share-with-other-users`(기본 `false`)와 `owner-user-ids`(볼 수 있는 사용자)로 정합니다. 허락을 받으면 `share-with-other-users`만 켜면 되고 새 `.env` 값은 필요 없습니다. 시세를 볼 수 없는 사용자도 코드로 코인을 골라 주문할 수 있습니다.

## 준비

- Java 25와 Docker를 설치합니다. Gradle은 포함된 실행 파일을 씁니다.
- `.env.example`의 항목을 같은 폴더의 `.env`에 직접 입력합니다. `.env`는 Git에 포함되지 않습니다.

| 변수 | 입력할 값 |
| --- | --- |
| `KIS_APP_KEY` | 모의투자 앱 키 |
| `KIS_APP_SECRET` | 모의투자 앱 시크릿 |
| `KIS_ACCOUNT_NO` | 해당 키에 연결된 모의계좌번호 앞 8자리 |
| `KIS_ACCOUNT_PRODUCT_CODE` | 계좌번호 뒤 2자리인 계좌상품코드 |

앞자리 0을 유지하고 계좌번호에 하이픈을 넣지 않습니다. 실투자 환경에서는 인증 전에 조회를 중단합니다.

선택 값(없어도 로컬 실행은 됩니다): `TOSS_CLIENT_ID`·`TOSS_CLIENT_SECRET`(없으면 broker-toss는 "설정 안 됨"으로 답함), `PASS_ACCOUNT_BROKER_KEY_OWNERS`(KIS 모의계좌 잔고를 볼 사용자 ID, 쉼표 목록), `PASS_AUTH_SIGNUP_ALLOWED_EMAILS`(가입을 허락할 주소 또는 `@도메인`), `PASS_NOTIFY_SLACK_WEBHOOK_URL`(운영 알림), 소셜 로그인 키. 전체 이름과 형식은 `docs/architecture/01-공통-인프라.md` 부록 C에 있습니다.

## 로컬 인프라

```bash
pnpm infra:up          # = sh infra/up.sh. MySQL 3306, Redis 6379, Mailpit 8025, Kafka 9092, Elasticsearch 9200,
                       #   Vitess 15306, Temporal 7233(화면 8233), Debezium Connect 8383
pnpm infra:observe     # (선택) Prometheus 9090, Grafana 3001, Jaeger 16686
pnpm infra:down        # 끄기 (데이터는 남음)
pnpm infra:check-ddl   # 설계 문서의 테이블을 실제 MySQL에 만들어 보는 검사
```

`pnpm` 명령은 웹과 함께 실행하는 상위 작업 폴더의 도구입니다. 이 저장소만 있으면 `sh infra/up.sh`, `docker compose -f infra/docker-compose.yml ...`을 직접 씁니다. 로컬 비밀번호는 `infra/compose.local.env`와 각 서버의 `application-local.yml`에 있는 **로컬 전용 값**입니다. 진짜 비밀값(증권사 키 등)은 `.env`에만 둡니다.

## 실행

먼저 로컬 인프라를 켭니다. 상위 작업 폴더에서:

```bash
pnpm dev                 # 웹(3000) + API 서버 13개 (broker-fake 빼고 위 표 전부)
pnpm dev -- --admin      # 관리자 화면(3003)도 함께
pnpm dev:api             # API 서버만
pnpm dev:fake-social     # 카카오·구글·네이버 버튼이 가짜 로그인 제공자(broker-fake-server 8099)로 연결됨. 로컬 전용
pnpm dev:fake-broker     # 가짜 증권사(8099)도 띄우고 broker-kis가 그쪽에서 시세·실시간 시세를 받음. 로컬 전용
```

`--fake-social`과 `--fake-broker`는 함께 쓸 수 있습니다(`pnpm dev -- --fake-broker --fake-social --admin`). 둘 다 `.env`에 새 값을 넣지 않아도 됩니다. `--fake-broker`는 broker-kis-server에 가짜 주소와 **가짜 키**를 넘기므로 `.env`에 진짜 KIS 키가 있어도 가짜 증권사로 보내지 않습니다. 다른 프로필(`local`·`test`가 아님)에서 가짜 주소를 주면 broker-kis-server가 시작하지 않습니다.

`pnpm dev`는 한 번 빌드한 뒤 서버마다 따로 실행해서 모든 서버 로그가 바로 보입니다. 실행 프로필은 `local`이 기본입니다. 가입 확인·비밀번호 재설정 메일은 Mailpit(`http://127.0.0.1:8025`)에서 봅니다.

서버 하나만 띄울 때는 이 폴더에서 `./gradlew :apps:<서버>:bootRun`(예: `:apps:account-server:bootRun`)을 씁니다. `./gradlew bootRun`만 쓰면 모든 서버가 함께 뜹니다.

업비트·빗썸 서버는 키 없이 시작하며, 거래소 접속을 막는 네트워크에서는 코인 시세만 실패합니다. KIS는 접근 토큰을 자주 새로 받으면 거절하니, 서버를 다시 켠 직후 조회가 실패하면 1분쯤 뒤에 다시 해 보세요.

서버는 어느 폴더에서 실행해도 `settings.gradle.kts`와 `gradlew`가 있는 백엔드 폴더를 찾아 그 안의 `.env`를 절대경로로 읽습니다. 다른 위치의 파일을 쓰려면 `-Dpass.env-file=<절대경로>`를 넘깁니다. 각 서버는 자기 `application.yaml`의 `pass.env.allowed`에 적힌 이름만 받습니다. 설정을 바꿨다면 서버를 재시작합니다.

### 서버 명령

운영자 계정(관리자 화면 로그인)은 가입 기능이 없고 명령으로만 만듭니다. 비밀번호는 터미널에서 입력하고(화면에 안 보임), 끝나면 OTP 앱에 등록할 링크가 한 번만 나옵니다.

```bash
pnpm auth:command create-operator --login-id=ops --name=운영자
pnpm auth:command unlock-operator --login-id=ops     # 5번 실패로 잠긴 운영자
pnpm auth:command unlock-user --email=me@example.com  # 모든 기기에서 잠긴 고객

pnpm instrument:command import-instruments --file=/절대경로/instruments.csv   # 형식: infra/seed/instruments-sample.csv
pnpm instrument:command import-holidays --file=/절대경로/holidays.csv         # 형식: infra/seed/holidays-sample.csv
pnpm instrument:command generate-calendar --market=US --year=2028           # 평일 기준으로 빈 날 채우기
pnpm instrument:command reindex-search                                        # MySQL에서 검색 색인 다시 만들기
```

이 명령은 해당 서버 jar를 웹 포트 없이 띄워 명령 하나만 실행합니다(`java -jar apps/<서버>/build/libs/<서버>.jar --spring.main.web-application-type=none --pass.command=<명령> [--옵션=값]`).

## 검사와 빌드

```bash
./gradlew check            # 테스트 + 모듈 의존 규칙 검사 + 4계층 검사 (Docker 없이)
./gradlew integrationTest  # 실제 MySQL 등을 Docker로 띄우는 테스트 (pnpm test:api:it)
./gradlew bootJar
```

테스트는 가짜 증권사 응답을 씁니다. 테스트 중에는 `gradle/test-hosts`에 적힌 주소만 찾을 수 있어 실제 증권사·거래소 서버에 요청이 나갈 수 없습니다. 빌드 결과는 `apps/<서버>/build/libs/`에 생깁니다. 백엔드 전용 린트 명령은 아직 없으며(ktlint 도입 예정), Kotlin 컴파일 과정에서 타입을 검사합니다.

배포용 실행 파일은 서버마다 `java -jar apps/<서버>/build/libs/<서버>.jar`로 실행합니다. 배포 서비스와 방식은 아직 정하지 않았습니다.

## 로그

모든 서버는 한 줄 JSON(ECS 형식) 로그를 표준 출력에 남깁니다. 요청마다 `traceId`가 붙고, 화면 오류에 보이는 확인 번호(`requestId`, 응답 헤더 `X-Request-Id`)와 같은 값이라 그 값으로 로그를 찾으면 됩니다. Kafka 이벤트에도 `traceId` 헤더가 실려 이어지는 처리까지 따라갈 수 있습니다. 로그를 쓰기 직전에 키 이름·값 모양으로 토큰·계좌번호를 한 번 더 가립니다. 지표는 `GET /actuator/prometheus`, 상태는 `GET /actuator/health`입니다(gateway는 관리 포트 18090·18091·18092). `pnpm infra:observe`를 켜 두면 추적이 Jaeger로 갑니다.

## KIS 모의계좌 잔고 (키 주인 전용)

- 국내 모의투자: `GET /api/account?environment=kr-demo`
- 미국 모의투자: `GET /api/account?environment=us-demo`
- `PASS_ACCOUNT_BROKER_KEY_OWNERS`에 있는 사용자만 볼 수 있고, 나머지는 증권사를 부르지 않고 404입니다. 나중에 관리자 화면으로 옮길 예정입니다.
- 계좌번호·앱 키·시크릿·토큰은 응답과 로그에 포함하지 않습니다.

조회 명세와 오류 확인 방법은 [계좌 조회 구현 근거](docs/계좌조회_구현.md)를 참고하세요. 앞으로 할 일은 [남은 작업](docs/남은작업.md)에 있습니다. 로컬 도구 설정, 작업 메모, 원본 참고 엑셀은 저장소에 포함하지 않습니다.
