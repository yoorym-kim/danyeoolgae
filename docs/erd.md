# ERD

마이그레이션(V1~V33)을 모두 적용한 PostgreSQL 16에서 뽑았다. 테이블은 24개다(Flyway 이력 제외). PK는 기본 키, FK는 외래 키, UK는 중복 금지다.

열을 바꾸는 마이그레이션을 추가하면 이 문서도 고친다.


## 계정과 우리집

우리집(`households`)이 반려동물, 장소, 기록의 주인이다. 한 사람은 우리집 하나에만 속하고(`household_members.user_id` 중복 금지), 권한은 모두 우리집 단위로 확인한다. 토큰은 원문이 아니라 해시만 저장한다.

```mermaid
erDiagram
    households ||--o{ household_members : "household_id"
    users ||--o| household_members : "user_id"
    users ||--o{ refresh_tokens : "user_id"
    users ||--o{ household_invites : "created_by"
    households ||--o{ household_invites : "household_id"
    users ||--o{ feedbacks : "user_id"
    users {
        int8 id PK
        varchar email UK
        varchar password_hash
        varchar nickname
        timestamp created_at
        timestamp deleted_at
        int8 kakao_id UK
        bool notify_analysis
        bool notify_deviation
        timestamp terms_agreed_at
        bool notify_digest
        time quiet_start
        time quiet_end
    }
    households {
        int8 id PK
        varchar name
        timestamp created_at
        timestamp deleted_at
    }
    household_members {
        int8 id PK
        int8 household_id FK
        int8 user_id FK, UK
        varchar role
    }
    household_invites {
        int8 id PK
        int8 household_id FK
        int8 created_by FK
        varchar token_hash UK
        timestamp expires_at
    }
    refresh_tokens {
        int8 id PK
        int8 user_id FK
        varchar token_hash UK
        timestamp expires_at
        bool revoked
        timestamp revoked_at
    }
    feedbacks {
        int8 id PK
        int8 user_id FK
        varchar content
        timestamp created_at
    }
```

## 반려동물, 장소, 구역

`scenes`는 카메라를 둔 자리, `zones`는 그 화면 위의 구역이고 좌표는 0~1이다. `zone_suggestions`는 AI가 구역을 찾는 요청과 답이다.

```mermaid
erDiagram
    scenes ||--o{ zones : "scene_id"
    scenes ||--o{ zone_suggestions : "scene_id"
    pets {
        int8 id PK
        int8 household_id FK
        varchar name
        varchar species
        varchar breed
        date birth_date
        int4 age_years
        numeric weight_kg
        bool neutered
        varchar photo_key
        timestamp created_at
        timestamp deleted_at
        varchar sex
        int4 rule_success
        int4 rule_increase_minutes
        timestamp rule_updated_at
    }
    scenes {
        int8 id PK
        int8 household_id FK
        varchar name
        timestamp created_at
        varchar image_key
    }
    zones {
        int8 id PK
        int8 scene_id FK
        varchar name
        varchar origin
        varchar polygon_json
    }
    zone_suggestions {
        int8 id PK
        int8 scene_id FK
        varchar image_key
        varchar status
        text zones_json
        timestamp created_at
    }
```

다른 묶음과의 연결: `pets.household_id` → `households`, `scenes.household_id` → `households`

## 외출 기록과 분석

외출 한 번이 `sessions` 한 행이다. 워커가 보낸 원본은 `analysis_results`에 그대로 두고, 아이마다 계산한 값은 `session_metrics`에 둔다. 보호자가 고친 구간은 원본에 쓰지 않고 `session_corrections`에 따로 둔다. 분석에 쓴 구역은 `sessions.zones_json`에 남겨 나중에 구역을 바꿔도 지난 리포트가 바뀌지 않는다.

```mermaid
erDiagram
    sessions ||--o{ session_pets : "session_id"
    sessions ||--o{ analysis_results : "session_id"
    sessions ||--o{ session_metrics : "session_id"
    sessions ||--o{ track_assignments : "session_id"
    sessions ||--o{ session_corrections : "session_id"
    sessions ||--o{ view_logs : "session_id"
    sessions {
        int8 id PK
        int8 household_id FK
        int8 scene_id FK
        varchar mode
        varchar status
        int4 planned_minutes
        timestamp started_at
        timestamp created_at
        varchar object_key
        varchar upload_id
        varchar content_type
        int8 size_bytes
        int4 part_size
        int4 total_parts
        float8 progress
        varchar model_version
        timestamp files_deleted_at
        text zones_json
        timestamp analyzed_at
    }
    session_pets {
        int8 id PK
        int8 session_id FK
        int8 pet_id FK
    }
    analysis_results {
        int8 id PK
        int8 session_id FK
        varchar idempotency_key UK
        varchar model_version
        text payload
        timestamp created_at
        int4 duration_sec
    }
    session_metrics {
        int8 id PK
        int8 session_id FK
        int8 pet_id FK
        int4 duration_sec
        int4 calm_after_sec
        int4 anxiety_onset_sec
        float8 door_zone_ratio
        float8 pacing_score
        int4 anxiety_index
        varchar grade
        bool learning
        varchar baseline_json
        varchar zone_stay_json
        timestamp created_at
        varchar narrative
        int4 visible_sec
        text habit_json
    }
    track_assignments {
        int8 id PK
        int8 session_id FK
        int4 track_id
        int8 pet_id FK
    }
    session_corrections {
        int8 id PK
        int8 session_id FK
        int8 pet_id FK
        int4 start_sec
        int4 end_sec
        varchar actual
    }
    outbox {
        int8 id PK
        varchar type
        varchar payload
        timestamp created_at
        bool published
    }
    view_logs {
        int8 id PK
        int8 session_id FK
        int8 user_id FK
        timestamp viewed_at
    }
```

다른 묶음과의 연결: `sessions.household_id` → `households`, `sessions.scene_id` → `scenes`, `session_pets.pet_id` → `pets`, `session_metrics.pet_id` → `pets`, `track_assignments.pet_id` → `pets`, `session_corrections.pet_id` → `pets`, `view_logs.user_id` → `users`

## 알림과 푸시

앱 안 알림을 먼저 저장하고 푸시는 보낼 시각(`push_due_at`)만 적는다.

```mermaid
erDiagram
    push_subscriptions ||--o{ push_deliveries : "subscription_id"
    notifications {
        int8 id PK
        int8 user_id FK
        int8 household_id FK
        varchar type
        int8 session_id FK
        int8 pet_id FK
        varchar metric
        float8 z_score
        bool is_read
        timestamp created_at
        date digest_date
        int4 digest_sessions
        timestamp push_due_at
    }
    push_subscriptions {
        int8 id PK
        int8 user_id FK
        varchar endpoint UK
        varchar p256dh
        varchar auth
        timestamp created_at
    }
    push_deliveries {
        int8 id PK
        int8 subscription_id FK
        varchar payload
        timestamp due_at
        int4 attempts
    }
    digest_runs {
        date run_date PK
    }
```

다른 묶음과의 연결: `notifications.household_id` → `households`, `notifications.pet_id` → `pets`, `notifications.session_id` → `sessions`, `notifications.user_id` → `users`, `push_subscriptions.user_id` → `users`

## 전문가 공유

링크는 기간 리포트나 외출 기록 하나를 가리킨다. 토큰은 해시로 저장하고, 보여 줄 장면은 `clips_json`에 고른 것만 넣는다.

```mermaid
erDiagram
    share_reports |o--o{ share_links : "report_id"
    share_reports {
        int8 id PK
        int8 household_id FK
        int8 pet_id FK
        date from_date
        date to_date
        int4 session_count
        text trend_json
        timestamp created_at
        varchar summary
    }
    share_links {
        int8 id PK
        int8 report_id FK
        varchar token_hash UK
        varchar scope
        timestamp expires_at
        timestamp revoked_at
        int4 access_count
        timestamp last_accessed_at
        timestamp created_at
        int8 session_id FK
        int8 pet_id FK
        text clips_json
    }
```

다른 묶음과의 연결: `share_reports.household_id` → `households`, `share_reports.pet_id` → `pets`, `share_links.pet_id` → `pets`, `share_links.session_id` → `sessions`
