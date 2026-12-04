-- 프로젝트별 데이터 격리: 플랜 코드·고객 이메일·외부 고객 키의 유일성을 "전체"가 아니라 "프로젝트 안"으로 좁힌다.
-- 전체 유일이면 프로젝트 B 가 A 와 같은 코드·이메일을 쓰지 못하고, 그 409 가 A 의 데이터 존재를 알려 준다.
-- project_id 가 NULL 인 기존 행(기본 프로젝트 소속 취급)은 NULL 끼리 같은 범위로 묶는다(COALESCE).
ALTER TABLE plans DROP CONSTRAINT uk_plans_code;
CREATE UNIQUE INDEX uk_plans_project_code ON plans (COALESCE(project_id, 0), code);

ALTER TABLE customers DROP CONSTRAINT uk_customers_email;
ALTER TABLE customers DROP CONSTRAINT uk_customers_external_key;
CREATE UNIQUE INDEX uk_customers_project_email ON customers (COALESCE(project_id, 0), email);
CREATE UNIQUE INDEX uk_customers_project_external_key ON customers (COALESCE(project_id, 0), external_key)
    WHERE external_key IS NOT NULL;
