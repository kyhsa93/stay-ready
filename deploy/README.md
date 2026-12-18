# Argo CD와 Helm으로 앱 배포

[Application](application.yaml)은 두 Git 소스를 합친다. main의 [차트](stay-ready)에서 Deployment와 ClusterIP Service를 각각 두 개 생성하고 gitops 브랜치 루트의 frontend.yaml과 backend.yaml에서 이미지 태그를 읽는다. 한 네임스페이스에 한 릴리스를 설치한다. 프론트엔드가 허용하는 내부 주소는 `http://backend:8080`이다.

## 첫 실행

1. 여러 소스와 외부 Helm 값 파일을 지원하는 Argo CD에 저장소 읽기 권한을 설정한다. GitHub Actions에는 이 저장소의 contents 쓰기, GHCR packages 쓰기와 gitops 브랜치 생성·갱신 권한이 필요하다. 기존 패키지가 있으면 저장소의 Actions 접근 권한을 확인한다.
2. GitHub Actions의 **GitOps images**에서 main을 선택해 **Run workflow**를 한 번 실행한다. CLI에서는 `gh workflow run gitops.yml --ref main`을 쓴다. 두 작업의 성공과 gitops 브랜치의 두 파일을 확인한다. 각각 JSON 문법의 YAML로 해당 서비스의 image.tag만 포함한다. 태그가 비었거나 40자리 소문자 16진수가 아니면 렌더링이 중단된다.
3. stay-ready 네임스페이스에 기존 [DB 스키마와 초기 데이터](../compose.yaml)를 적용한 MySQL을 연결한다. [기본값](stay-ready/values.yaml)의 database 호스트, DB 이름·사용자, 리전과 시크릿 ID를 환경에 맞춰 변경한다. 이 차트는 앱 두 개만 관리한다. 모의 서비스, LocalStack과 DB를 설치하지 않는다. 기본 AWS 설정에서 모의 연동은 꺼진다.
4. 같은 네임스페이스에 stayready-backend ServiceAccount를 만들고 해당 [Secrets Manager 시크릿](../README.md#서버-시작과-시크릿)의 조회 권한을 실행 역할로 제공한다. stayready-operator Secret의 STAYREADY_OPERATOR_TOKEN 키에 서버의 운영자 토큰을 넣는다. 비공개 이미지라면 GHCR 읽기용 Secret을 만들고 차트 imagePullSecrets에 `[{name: ghcr-pull}]`을 지정한다. 자격 증명은 Git에 기록하지 않는다.
5. 대상 클러스터와 기본 프로젝트 권한을 확인한 뒤 `kubectl apply -f deploy/application.yaml`을 실행한다. 자동 동기화, 삭제 반영과 드리프트 복구가 활성화된다. Argo CD에서 Synced 및 Healthy를 확인하고 `kubectl -n stay-ready port-forward svc/frontend 3000:3000`으로 로컬에서 연다. 운영자 인증 프록시 없이 공개하지 않는다.

## 후속 변경

[워크플로](../.github/workflows/gitops.yml)는 main 푸시 전후를 비교해 frontend/와 backend/ 중 바뀐 디렉터리만 빌드한다. 둘 다 바뀌면 병렬 실행한다. linux/amd64 이미지 이름은 ghcr.io/kyhsa93/stay-ready-frontend와 ghcr.io/kyhsa93/stay-ready-backend이며 태그는 푸시의 최종 커밋 SHA다. 수동 실행은 두 이미지를 모두 빌드한다.

이미지 푸시가 성공한 서비스만 값 파일을 갱신한다. 다른 서비스가 실패해도 성공한 서비스는 독립적으로 반영된다. Git 쓰기가 충돌하면 최신 값에서 재시도하고 더 오래된 빌드는 건너뛴다. gitops 브랜치의 자동 생성 파일은 직접 편집하지 않는다. 실패 시 해당 작업을 재실행하고 롤백은 main에서 해당 코드 변경을 revert한 PR로 진행한다.

## 로컬 검증

Git, Bash, jq, Helm 3을 준비해 저장소 루트에서 `bash .github/scripts/test-gitops.sh`를 실행한다. 임시 원격 저장소에서 경로 판정, 동시 갱신, 역순 완료, 중복 실행과 Helm 렌더링을 검증한다. 최초 게시 후 실제 값을 확인할 때는 다음 명령을 쓴다.

```sh
git fetch origin gitops
values=$(mktemp -d)
git show FETCH_HEAD:frontend.yaml > "$values/frontend.yaml"
git show FETCH_HEAD:backend.yaml > "$values/backend.yaml"
helm template stay-ready deploy/stay-ready -f "$values/frontend.yaml" -f "$values/backend.yaml"
```
