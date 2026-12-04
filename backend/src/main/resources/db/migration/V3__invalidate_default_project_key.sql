-- V2 가 시드한 기본 프로젝트의 API Key 는 소스에 적힌 고정 문자열이라 누구나 알 수 있다.
-- API Key 인증이 기본으로 켜지므로, 시드 키가 그대로 남아 있으면 인증이 의미가 없다.
-- 해시를 무작위 값으로 바꿔 시드 키를 무효화한다(원문을 아는 사람이 없는 키가 된다).
-- 기본 프로젝트의 데이터(project_id)는 그대로 유지된다. 새 키는 관리자 API 로 프로젝트를 만들어 발급한다.
UPDATE projects
   SET api_key_hash = encode(sha256(convert_to(gen_random_uuid()::text, 'UTF8')), 'hex'),
       updated_at   = now()
 WHERE api_key_prefix = 'pk_default'
   AND api_key_hash = encode(sha256('subflow-default-project-key'::bytea), 'hex');
