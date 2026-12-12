#!/usr/bin/env bash
set -euo pipefail

: "${RELEASE_VERSION:?RELEASE_VERSION is required}"
: "${GITHUB_REPOSITORY:?GITHUB_REPOSITORY is required}"

NEXT_VERSION_INPUT=${NEXT_VERSION_INPUT:-}
DRY_RUN=${DRY_RUN:-false}
SOURCE_BRANCH=${SOURCE_BRANCH:-master}
SCRIPT_DIR=$(cd -- "$(dirname -- "$0")" && pwd)
RELEASE_PLUGIN=org.apache.maven.plugins:maven-release-plugin:3.3.1
WORK_ROOT=$PWD
# Maven preparation and the recovery checkouts must not replace the dispatch source.
SOURCE_COMMIT=$(git rev-parse HEAD)
TEMP_DIR=$(mktemp -d)
trap 'rm -rf "$TEMP_DIR"' EXIT

die() {
  echo "::error::$*" >&2
  exit 1
}

read_pom_version() {
  python3 -c "import xml.etree.ElementTree as ET; print(ET.parse('pom.xml').findtext('{http://maven.apache.org/POM/4.0.0}version', '').strip())"
}

[[ "$DRY_RUN" == true || "$DRY_RUN" == false ]] || die 'DRY_RUN must be true or false'
[[ "${SKIP_TESTS:-false}" == false ]] || die 'Release qualification must run unit tests'
if [[ "$SOURCE_BRANCH" != master && "$DRY_RUN" != true ]]; then
  die "Real releases must be dispatched from master, not $SOURCE_BRANCH"
fi

python3 "$SCRIPT_DIR/release-version-plan.py" \
  --release "$RELEASE_VERSION" \
  --next-development-version "$NEXT_VERSION_INPUT" \
  --github-output "$TEMP_DIR/plan"
# Planner outputs contain only validated semantic versions and derived branch names.
source "$TEMP_DIR/plan"
RELEASE_VERSION=$release
NEXT_VERSION=$next
TAG_NAME="v$RELEASE_VERSION"
RELEASE_BRANCH="release/$TAG_NAME"
NEXT_BRANCH="release/prepare-next-$NEXT_VERSION"
CURRENT_VERSION=$(read_pom_version)
[[ "$CURRENT_VERSION" == "$RELEASE_VERSION-SNAPSHOT" ]] \
  || die "Release $RELEASE_VERSION does not match current version $CURRENT_VERSION"
[[ -z "$(git status --porcelain)" ]] || die 'Release preparation requires a clean checkout and index'

verify_metadata() {
  local expected=$1
  local release_mode=$2
  local maven_version
  maven_version=$(read_pom_version)
  test "$maven_version" = "$expected"

  EXPECTED_VERSION="$expected" RELEASE_MODE="$release_mode" python3 - <<'PY'
import json
import os
import re
from pathlib import Path
import xml.etree.ElementTree as ET

expected = os.environ['EXPECTED_VERSION']
ns = '{http://maven.apache.org/POM/4.0.0}'
for path in sorted(Path('.').glob('*/pom.xml')):
    pom = ET.parse(path).getroot()
    parent = pom.find(ns + 'parent')
    if parent is not None and parent.findtext(ns + 'artifactId') == 'audioin-parent':
        if parent.findtext(ns + 'version') != expected:
            raise SystemExit(f'{path} parent version does not match {expected!r}')
        explicit_version = pom.findtext(ns + 'version')
        if explicit_version is not None and explicit_version != expected:
            raise SystemExit(f'{path} version does not match {expected!r}')
release_mode = os.environ['RELEASE_MODE'] == 'true'

citation = Path('CITATION.cff').read_text(encoding='utf-8')
version_match = re.search(r'^version: "([^"]+)"$', citation, flags=re.MULTILINE)
if not version_match or version_match.group(1) != expected:
    raise SystemExit(f'CITATION.cff version does not match {expected!r}')
has_date_released = bool(re.search(r'^date-released: ', citation, flags=re.MULTILINE))
if release_mode and not has_date_released:
    raise SystemExit('CITATION.cff date-released is missing')
if not release_mode and has_date_released:
    raise SystemExit('CITATION.cff still contains date-released for a development snapshot')

citation_md = Path('CITATION.md').read_text(encoding='utf-8')
preferred = re.search(r'Audio Analyzer\*\*\. Version ([^.]+(?:\.[^.]+){1,2}(?:-SNAPSHOT)?)\.', citation_md)
bibtex = re.search(r'^\s*version\s+= \{([^}]+)\},$', citation_md, flags=re.MULTILINE)
if not preferred or preferred.group(1) != expected:
    raise SystemExit(f'CITATION.md preferred citation version does not match {expected!r}')
if not bibtex or bibtex.group(1) != expected:
    raise SystemExit(f'CITATION.md BibTeX version does not match {expected!r}')
has_bibtex_date = bool(re.search(r'^\s*date\s+= \{[^}]+\},$', citation_md, flags=re.MULTILINE))
if release_mode and not has_bibtex_date:
    raise SystemExit('CITATION.md BibTeX release date is missing')
if not release_mode and has_bibtex_date:
    raise SystemExit('CITATION.md still contains a BibTeX release date for a development snapshot')

with open('.zenodo.json', encoding='utf-8') as handle:
    zenodo = json.load(handle)
if zenodo.get('version') != expected:
    raise SystemExit(f'.zenodo.json version {zenodo.get("version")!r} != {expected!r}')
has_publication_date = 'publication_date' in zenodo
if release_mode and not has_publication_date:
    raise SystemExit('.zenodo.json publication_date is missing')
if not release_mode and has_publication_date:
    raise SystemExit('.zenodo.json still contains publication_date')

with open('codemeta.json', encoding='utf-8') as handle:
    codemeta = json.load(handle)
if codemeta.get('version') != expected:
    raise SystemExit(f'codemeta.json version {codemeta.get("version")!r} != {expected!r}')
has_date_published = 'datePublished' in codemeta
if release_mode and not has_date_published:
    raise SystemExit('codemeta.json datePublished is missing')
if not release_mode and has_date_published:
    raise SystemExit('codemeta.json still contains datePublished for a development snapshot')
PY
}


verify_metadata "$CURRENT_VERSION" false
git fetch --prune origin --tags '+refs/heads/*:refs/remotes/origin/*'
if [[ "$DRY_RUN" != true ]]; then
  [[ "$SOURCE_COMMIT" == "$(git rev-parse origin/master)" ]] \
    || die 'Real releases must start at the fetched master commit'
fi

TAG_EXISTS=false
RELEASE_BRANCH_EXISTS=false
NEXT_BRANCH_EXISTS=false
if git show-ref --verify --quiet "refs/tags/$TAG_NAME"; then TAG_EXISTS=true; fi
if git show-ref --verify --quiet "refs/remotes/origin/$RELEASE_BRANCH"; then RELEASE_BRANCH_EXISTS=true; fi
if git show-ref --verify --quiet "refs/remotes/origin/$NEXT_BRANCH"; then NEXT_BRANCH_EXISTS=true; fi

# API failures must stop the release rather than be treated as an absent release.
RELEASE_INFO=$(gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" --paginate \
  --jq ".[] | select(.tag_name == \"$TAG_NAME\") | [.id, (if .draft then \"draft\" else \"published\" end)] | @tsv")
RELEASE_ID=
STATE=new
if [[ -n "$RELEASE_INFO" ]]; then
  IFS=$'\t' read -r RELEASE_ID STATE <<< "$RELEASE_INFO"
  [[ "$TAG_EXISTS" == true ]] || die "GitHub release $TAG_NAME exists without its tag"
elif [[ "$TAG_EXISTS" == true ]]; then
  STATE=tagged
fi

if [[ "$TAG_EXISTS" == false ]]; then
  [[ "$RELEASE_BRANCH_EXISTS" == false && "$NEXT_BRANCH_EXISTS" == false ]] \
    || die 'A release/development branch exists without the expected release tag'
else
  [[ "$RELEASE_BRANCH_EXISTS" == true && "$NEXT_BRANCH_EXISTS" == true ]] \
    || die "Recovery requires both $RELEASE_BRANCH and $NEXT_BRANCH"
  [[ "$(git cat-file -t "refs/tags/$TAG_NAME")" == tag ]] \
    || die "Recovery requires an annotated Maven release tag: $TAG_NAME"
  [[ "$(git rev-parse "$TAG_NAME^{commit}")" == "$(git rev-parse "origin/$RELEASE_BRANCH")" ]] \
    || die "$TAG_NAME and $RELEASE_BRANCH point to different commits"
fi

echo "Release state: $STATE"
echo "Release version: $RELEASE_VERSION"
echo "Next development version: $NEXT_VERSION"

if [[ "$STATE" == new ]]; then
  git switch --create "release/work-$RELEASE_VERSION"
  # The outer profile includes the otherwise inactive screenshot module in version
  # rewriting. Only its Docker/Failsafe tests are skipped; unit tests still run.
  ./mvnw -B -Pscreenshot-tests "$RELEASE_PLUGIN:prepare" \
    -Dresume=false -DpushChanges=false -DautoVersionSubmodules=true \
    -DreleaseVersion="$RELEASE_VERSION" -DdevelopmentVersion="$NEXT_VERSION" \
    -Dtag="$TAG_NAME" -DskipITs=true -Darguments=-DskipITs=true
  NEXT_COMMIT=$(git rev-parse HEAD)
  PERFORM_GOALS=package
  PERFORM_ARGUMENTS='-DskipTests=true -DskipITs=true'
else
  NEXT_COMMIT=$(git rev-parse "origin/$NEXT_BRANCH")
  # perform has no -Dtag parameter. Restore only its documented SCM descriptor;
  # recovery earns a fresh full verification instead of asserting prior success.
  cat > release.properties <<EOF
scm.url=scm:git:https://github.com/$GITHUB_REPOSITORY.git
scm.tag=$TAG_NAME
EOF
  PERFORM_GOALS='clean verify'
  PERFORM_ARGUMENTS=-DskipITs=true
fi

RELEASE_COMMIT=$(git rev-parse "$TAG_NAME^{commit}")
python3 "$SCRIPT_DIR/check-release-ancestry.py" "$SOURCE_COMMIT" "$RELEASE_COMMIT" "$NEXT_COMMIT"
git checkout --detach "$TAG_NAME"
verify_metadata "$RELEASE_VERSION" true
git checkout --detach "$NEXT_COMMIT"
verify_metadata "$NEXT_VERSION" false

./mvnw -B -Pscreenshot-tests "$RELEASE_PLUGIN:perform" \
  -DlocalCheckout=true -DscmShallowClone=false \
  -Dgoals="$PERFORM_GOALS" -Darguments="$PERFORM_ARGUMENTS"

RELEASE_BUILD_ROOT="$WORK_ROOT/target/checkout"
[[ "$(git -C "$RELEASE_BUILD_ROOT" rev-parse HEAD)" == "$RELEASE_COMMIT" ]] \
  || die 'Maven perform did not build the expected release commit'
(cd "$RELEASE_BUILD_ROOT" && verify_metadata "$RELEASE_VERSION" true)

ARTIFACTS_DIR="$WORK_ROOT/target/release-artifacts"
rm -rf -- "$ARTIFACTS_DIR"
python3 "$SCRIPT_DIR/prepare-release-assets.py" \
  --build-root "$RELEASE_BUILD_ROOT" --version "$RELEASE_VERSION" --output-dir "$ARTIFACTS_DIR"
(cd "$ARTIFACTS_DIR" && sha256sum --check SHA256SUMS)

if [[ "$DRY_RUN" == true ]]; then
  echo 'Dry run completed; local Maven commits, tag and artifacts were checked. No remote refs, release or PR were changed.'
  exit 0
fi

if [[ "$STATE" == new ]]; then
  # Publish the already-created Maven commits/tag together; never push master.
  git push --atomic origin \
    "$RELEASE_COMMIT:refs/heads/$RELEASE_BRANCH" \
    "refs/tags/$TAG_NAME:refs/tags/$TAG_NAME" \
    "$NEXT_COMMIT:refs/heads/$NEXT_BRANCH"
  STATE=tagged
fi

if [[ "$STATE" == tagged ]]; then
  gh release create "$TAG_NAME" --verify-tag --draft \
    --title "Audio Analyzer $RELEASE_VERSION" --generate-notes
  RELEASE_ID=$(gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" --paginate \
    --jq ".[] | select(.tag_name == \"$TAG_NAME\" and .draft == true) | .id")
  [[ "$RELEASE_ID" =~ ^[0-9]+$ ]] \
    || die "Expected exactly one numeric ID for draft release $TAG_NAME"
  STATE=draft
fi

check_assets() {
  gh api "repos/$GITHUB_REPOSITORY/releases/$RELEASE_ID/assets?per_page=100" --paginate \
    --jq '.[] | [.name, (.digest // "")] | @tsv' > "$TEMP_DIR/remote-assets"
  python3 - "$ARTIFACTS_DIR" "$TEMP_DIR/remote-assets" "$TEMP_DIR/missing-assets" <<'PYASSETS'
import hashlib
from pathlib import Path
import sys

directory, remote, missing = map(Path, sys.argv[1:])
expected = {path.name: path for path in directory.iterdir() if path.is_file()}
if not expected:
    raise SystemExit('Refusing to publish an empty release')
seen = set()
for line in remote.read_text().splitlines():
    name, digest = line.split('\t', 1)
    if name not in expected or name in seen:
        raise SystemExit(f'Unexpected or duplicate remote release asset: {name}')
    wanted = 'sha256:' + hashlib.sha256(expected[name].read_bytes()).hexdigest()
    if digest != wanted:
        raise SystemExit(f'Existing asset differs or has no SHA-256 digest: {name}; refusing to overwrite it')
    seen.add(name)
missing.write_bytes(b''.join(
    str(expected[name]).encode() + b'\0' for name in sorted(expected.keys() - seen)
))
PYASSETS
}

check_assets
mapfile -d '' MISSING_ASSETS < "$TEMP_DIR/missing-assets"
if [[ "$STATE" == draft ]]; then
  if [[ ${#MISSING_ASSETS[@]} -gt 0 ]]; then
    gh release upload "$TAG_NAME" "${MISSING_ASSETS[@]}"
  fi
  check_assets
  [[ ! -s "$TEMP_DIR/missing-assets" ]] || die 'Release upload is incomplete'
  gh release edit "$TAG_NAME" --draft=false --latest
elif [[ -s "$TEMP_DIR/missing-assets" ]]; then
  die 'Published release is incomplete; its assets will not be modified'
fi
[[ "$(gh release view "$TAG_NAME" --json isDraft --jq .isDraft)" == false ]] \
  || die 'Release remains a draft'

cat > "$TEMP_DIR/next-development-pr.md" <<EOF
Maven Release Plugin prepared the next development iteration after release $RELEASE_VERSION.

## Changes

- Set every Maven module, including the screenshot profile, to $NEXT_VERSION.
- Update CITATION.cff, CITATION.md, .zenodo.json and codemeta.json.
- Remove release-only dates from development metadata.

The release tag and this development commit were generated by Maven and pushed together. The release tag was checked before publication; master is updated through this pull request.
EOF

PR_INFO=$(gh pr list --base master --head "$NEXT_BRANCH" --state all \
  --json number,state --jq '.[0] | if . == null then "" else "\(.number) \(.state)" end')
if [[ -z "$PR_INFO" ]]; then
  gh pr create --title "Prepare next development version $NEXT_VERSION" \
    --body-file "$TEMP_DIR/next-development-pr.md" --base master --head "$NEXT_BRANCH"
else
  read -r PR_NUMBER PR_STATE <<< "$PR_INFO"
  [[ "$PR_STATE" != CLOSED ]] || die "Next-development PR #$PR_NUMBER was closed; refusing to replace it"
  echo "Next-development PR #$PR_NUMBER is $PR_STATE; preserving it."
fi
