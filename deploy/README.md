# Argo CD와 Helm으로 앱 배포

Argo CD Application은 이 저장소 밖에서 관리한다. main의 `deploy/`가 [Helm 차트](Chart.yaml) 루트다. Argo CD는 같은 디렉터리의 [values.yaml](values.yaml)을 사용한다. 차트는 Deployment와 ClusterIP Service를 각각 두 개 생성한다. 한 네임스페이스에 한 릴리스를 설치한다. 프론트엔드가 허용하는 내부 주소는 `http://backend:8080`이다.

## 첫 실행

1. Argo CD에 저장소 읽기 권한을 설정한다. GitHub Actions에는 GITHUB_TOKEN의 contents 쓰기와 GHCR packages 쓰기 권한이 필요하다. main에 직접 푸시를 막는 보호 규칙이 있으면 태그 갱신이 실패한다. 기존 패키지가 있으면 저장소의 Actions 접근 권한을 확인한다.
2. GitHub Actions의 **GitOps images**에서 main을 선택해 **Run workflow**를 한 번 실행한다. CLI에서는 `gh workflow run gitops.yml --ref main`을 쓴다. 두 이미지 작업이 성공하고 main의 deploy/values.yaml에 frontend.image.tag와 backend.image.tag가 모두 채워졌는지 확인한다. 태그가 비었거나 40자리 소문자 16진수가 아니면 렌더링이 중단된다.
3. stay-ready 네임스페이스에 기존 [DB 스키마와 초기 데이터](../compose.yaml)를 적용한 MySQL을 연결한다. [기본값](values.yaml)의 database 호스트, DB 이름·사용자, 리전과 시크릿 ID를 환경에 맞춰 변경한다. 이 차트는 앱 두 개만 관리한다. 모의 서비스, LocalStack과 DB를 설치하지 않는다. 기본 AWS 설정에서 모의 연동은 꺼진다.
4. 같은 네임스페이스에 stayready-backend ServiceAccount를 만들고 해당 [Secrets Manager 시크릿](../README.md#서버-시작과-시크릿)의 조회 권한을 실행 역할로 제공한다. stayready-operator Secret의 STAYREADY_OPERATOR_TOKEN 키에 서버의 운영자 토큰을 넣는다. 비공개 이미지라면 GHCR 읽기용 Secret을 만들고 차트 imagePullSecrets에 `[{name: ghcr-pull}]`을 지정한다. 자격 증명은 Git에 기록하지 않는다.
5. Argo CD UI 또는 별도 GitOps 저장소에서 아래 설정으로 Application을 등록한다. 대상 클러스터, 네임스페이스와 동기화 정책은 배포 환경에 맞춰 지정한다.

| 항목 | 설정값 |
|---|---|
| 저장소 | `https://github.com/kyhsa93/stay-ready.git` |
| 리비전 | `main` |
| 차트 경로 | `deploy` |
| Helm 값 파일 | 기본 `values.yaml` 사용. 기존 외부 값 파일 두 개는 제거한다. |

Argo CD에서 Synced 및 Healthy를 확인하고 `kubectl -n stay-ready port-forward svc/frontend 3000:3000`으로 로컬에서 연다. 운영자 인증 프록시 없이 공개하지 않는다.

## 후속 변경

[워크플로](../.github/workflows/gitops.yml)는 main 푸시 전후를 비교해 frontend/와 backend/ 중 바뀐 디렉터리만 빌드한다. 둘 다 바뀌면 병렬 실행한다. linux/amd64 이미지 이름은 ghcr.io/kyhsa93/stay-ready-frontend와 ghcr.io/kyhsa93/stay-ready-backend이며 태그는 푸시의 최종 커밋 SHA다. 수동 실행은 두 이미지를 모두 빌드한다.

이미지 게시에 성공한 작업만 GITHUB_TOKEN으로 main에 자동 커밋한다. deploy/values.yaml에서 해당 서비스의 image.tag 한 줄만 변경하고 나머지 값은 그대로 유지한다. 태그는 큰따옴표로 감싼 문자열 형식을 유지한다. 다른 서비스가 실패하면 성공한 서비스의 변경만 반영된다. Git 쓰기가 충돌하면 최신 main에서 재시도한다. 서비스 소스가 이미 달라졌거나 더 최신 태그가 반영됐다면 이전 빌드를 건너뛴다. 태그만 바뀐 커밋은 빌드 대상 경로에 해당하지 않는다.

기존 Application은 두 태그가 채워진 뒤 위 표대로 전환한다. 이전 배포 브랜치는 더 이상 갱신하지 않는다. 실패한 작업은 재실행하고 롤백은 main에서 해당 코드 변경을 revert하는 PR로 진행한다.

## 로컬 검증

Git, Bash, Ruby, Helm 3을 준비해 저장소 루트에서 `bash .github/scripts/test-gitops.sh`를 실행한다. 임시 원격 저장소에서 경로 판정, 동시 갱신, 역순 완료, 중복 실행, 다른 값 보존과 Helm 렌더링을 검증한다. 최초 게시 후 실제 값은 아래 명령으로 확인한다.

```sh
git fetch origin main
values=$(mktemp -d)
git archive FETCH_HEAD deploy | tar -x -C "$values"
helm template stay-ready "$values/deploy"
```
