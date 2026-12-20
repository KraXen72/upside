#!/usr/bin/env bash
# Releases the Upside library: bump, test, commit, tag, push, GitHub release. JitPack then builds
# the tag on the first request. Run `scripts/release.sh --help` for usage.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

PROPERTIES="gradle.properties"
GH_USER="${UPSIDE_GH_USER:-KraXen72}"
JITPACK_GROUP="com/github/KraXen72/upside"

usage() {
	cat <<'EOF'
Usage: scripts/release.sh [minor|patch|major|X.Y.Z] [options]

Bumps the version in gradle.properties (minor by default), runs the tests, commits and tags the
release, then pushes it and creates the GitHub release. JitPack builds the tag afterwards.

Options:
  --yes             Skip the release-notes editor and the final confirmation (also when CI is set)
  -m, --message T   Use T as the release notes instead of opening $EDITOR
  --resume          Finish an interrupted release of the current version: push the commit and the
                    tag and create the GitHub release, without bumping or rebuilding

Agents: scripts/release.sh patch --yes
EOF
}

die() {
	echo "error: $*" >&2
	exit 1
}

current_version() {
	sed -n 's/^version=//p' "$PROPERTIES"
}

# prints the bumped version; an explicit X.Y.Z is used as is
next_version() {
	local bump="$1" major minor patch
	IFS=. read -r major minor patch <<<"$(current_version)"
	case "$bump" in
	major) echo "$((major + 1)).0.0" ;;
	minor) echo "$major.$((minor + 1)).0" ;;
	patch) echo "$major.$minor.$((patch + 1))" ;;
	[0-9]*.[0-9]*.[0-9]*) echo "$bump" ;;
	*) die "unknown bump '$bump'; use minor, patch, major or X.Y.Z" ;;
	esac
}

last_release_tag() {
	git tag --list '[0-9]*.[0-9]*.[0-9]*' --merged HEAD | sort -V | tail -n 1 || true
}

notes_file_for() {
	echo "build/release-notes-$1.md"
}

# writes the commit subjects since the previous release into the notes file
write_notes() {
	local file="$1" since range
	since="$(last_release_tag)"
	range="HEAD"
	[[ -n "$since" ]] && range="$since..HEAD"

	mkdir -p "$(dirname "$file")"
	{
		echo "## Changes"
		echo
		git log --no-merges --reverse --format='- %s' "$range"
	} >"$file"
}

# reads one line from the terminal; end of input cancels, since nobody can answer
ask() {
	local prompt="$1" answer
	if ! read -r -p "$prompt" answer; then
		echo >&2
		die "no answer (end of input); pass --yes to release without questions"
	fi
	REPLY="$answer"
}

confirm() {
	ask "$1 [y/N] "
	[[ "$REPLY" == y || "$REPLY" == Y ]] || die "stopped; run 'scripts/release.sh --resume' to continue later"
}

github_token() {
	gh auth token --user "$GH_USER" 2>/dev/null || die "gh is not logged in as $GH_USER (gh auth login)"
}

github_repo() {
	local url
	url="$(git remote get-url origin 2>/dev/null)" || die "no 'origin' remote; create the GitHub repository and add it"
	sed -E 's#^.*github\.com[:/]##; s#\.git$##' <<<"$url"
}

# pushes the release commit and tag, creates the GitHub release, and asks JitPack to build it
upload() {
	local version="$1" notes="$2" token repo
	repo="$(github_repo)"
	git push origin HEAD
	git push origin "$version"

	token="$(github_token)"
	if ! GH_TOKEN="$token" gh release view "$version" --repo "$repo" >/dev/null 2>&1; then
		GH_TOKEN="$token" gh release create "$version" --repo "$repo" --title "Upside $version" --notes-file "$notes"
	fi

	# JitPack builds on the first request for a version; this request starts the build
	curl -fsS -o /dev/null --max-time 10 "https://jitpack.io/$JITPACK_GROUP/$version/" || true
	echo "Released Upside $version: https://github.com/$repo/releases/tag/$version"
	echo "JitPack build log: https://jitpack.io/$JITPACK_GROUP/$version/build.log"
}

main() {
	local bump=minor yes=false resume=false message=""
	case "${CI:-}" in "" | 0 | false) ;; *) yes=true ;; esac

	while [[ $# -gt 0 ]]; do
		case "$1" in
		--yes) yes=true ;;
		--resume) resume=true ;;
		-m | --message)
			message="${2:?$1 needs the release notes}"
			shift
			;;
		-h | --help)
			usage
			return
			;;
		-*) die "unknown option $1" ;;
		*) bump="$1" ;;
		esac
		shift
	done

	github_repo >/dev/null
	github_token >/dev/null

	if $resume; then
		local version notes
		version="$(current_version)"
		git rev-parse -q --verify "refs/tags/$version" >/dev/null || die "tag $version does not exist; nothing to resume"
		notes="$(notes_file_for "$version")"
		[[ -f "$notes" ]] || write_notes "$notes"
		upload "$version" "$notes"
		return
	fi

	[[ -z "$(git status --porcelain)" ]] || die "the working tree has uncommitted changes"

	local version notes
	version="$(next_version "$bump")"
	git rev-parse -q --verify "refs/tags/$version" >/dev/null && die "tag $version already exists"

	notes="$(notes_file_for "$version")"
	if [[ -n "$message" ]]; then
		mkdir -p "$(dirname "$notes")"
		printf '%s\n' "$message" >"$notes"
	else
		write_notes "$notes"
		if ! $yes; then
			"${EDITOR:-nano}" "$notes"
			ask "Edit $notes until it reads right, then press Enter to continue. "
		fi
	fi

	./gradlew test
	sed -i "s/^version=.*/version=$version/" "$PROPERTIES"
	./gradlew publishToMavenLocal

	# empty when releasing the version already in gradle.properties, e.g. the first release
	git add "$PROPERTIES"
	git commit --allow-empty -m "Release $version"
	git tag -a "$version" -m "Upside $version"

	if ! $yes; then
		echo
		cat "$notes"
		echo
		confirm "Push $(git branch --show-current) and $version, and publish Upside $version on GitHub?"
	fi
	upload "$version" "$notes"
}

main "$@"
