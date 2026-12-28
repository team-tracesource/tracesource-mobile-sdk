#!/bin/bash
# Runs the SDK against the real Api on this computer: scripts/join-api/run.sh <Api folder>
# Build the Api first. MONGO_URL (a replica set) and REDIS_URL must point at EMPTY, throwaway ones.
# Every key is made up for this run and never printed. The staff calls are stand-ins: see StandInCalls.cs.
# WAIT_FOR_EXPIRY=1 also waits 16 minutes for a real token to end.
set -euo pipefail
api=$(cd "$1" && pwd)
: "${MONGO_URL:?}" "${REDIS_URL:?}"
here=$(cd "$(dirname "$0")" && pwd)
port=${PORT:-5311}
base="http://127.0.0.1:$port/api/v1"
work=$(mktemp -d "${TMPDIR:-/tmp}/join.XXXXXX")
server=
trap '[ -z "$server" ] || kill "$server" 2>/dev/null; [ -n "${KEEP:-}" ] || rm -rf "$work"' EXIT

# In its own folder: no .env of the Api is ever read, and nothing is written there.
cp -cR "$api/bin/Debug/net10.0" "$work/api" 2>/dev/null || cp -R "$api/bin/Debug/net10.0" "$work/api"
cp "$here"/StandIn* "$work"
dotnet build "$work/StandIn.csproj" -m:2 -v q -nologo -p:ApiBin="$work/api" -o "$work/out" >"$work/build.log" || { cat "$work/build.log"; exit 1; }

secret() { openssl rand -hex 32; }
dev=$(secret)
(cd "$work/api" && exec env -i PATH="$PATH" HOME="$HOME" DOTNET_PROCESSOR_COUNT=3 \
    ASPNETCORE_ENVIRONMENT=Production ASPNETCORE_URLS="http://127.0.0.1:$port" APP_MODE=webapi \
    MONGODB_CONNECTION_STRING="$MONGO_URL" MONGODB_DATABASE_NAME=SdkJoin REDIS_URL="$REDIS_URL" \
    JWT_KEY="$(secret)" JWT_ISSUER=join JWT_AUDIENCE=join JWT_DURATION_IN_MINUTES=60 \
    ENDUSER_JWT_KEY="$(secret)" FORM_WEBHOOK_SECRET_ENCRYPTION_KEY="$(openssl rand -base64 32)" \
    POLAR_API_URL=http://127.0.0.1:9 CORS_ALLOWED_ORIGINS=http://localhost \
    AGENT_PROVIDER=none AGENT_API_KEY=none AGENT_BASE_URL=http://127.0.0.1:9 AGENT_MODEL=none GOOGLE_WEB_CLIENT_ID=none \
    R2_ACCOUNT_ID=none R2_ACCESS_KEY_ID=none R2_SECRET_ACCESS_KEY=none \
    R2_BUCKET_NAME=none R2_PUBLIC_BUCKET_NAME=none R2_PUBLIC_BUCKET_DOMAIN=example.invalid \
    DEV_TESTING_ENDPOINTS_ENABLED=true DEV_TESTING_SECRET="$dev" \
    DOTNET_STARTUP_HOOKS="$work/out/StandIn.dll" dotnet TraceSource.Api.dll) >"$work/api.log" 2>&1 &
server=$!
for _ in $(seq 120); do curl -sf -o /dev/null "http://127.0.0.1:$port/openapi/developer.json" && break; kill -0 "$server"; sleep 1; done

# A member signs up and makes a key the way a partner would. Only the plan and the email check are skipped.
post() { curl -sS --fail-with-body -H 'Content-Type: application/json' "${@:3}" -d "$2" "$base$1"; }
workspace() { # name -> sets $member
    local answer id
    answer=$(post /auth/register "{\"firstName\":\"$1\",\"lastName\":\"Join\",\"email\":\"$1@example.com\",\"password\":\"Aa1!$(openssl rand -hex 8)\"}")
    member=$(jq -r .data.token.accessToken <<<"$answer")
    post /dev/verify-email "{\"email\":\"$1@example.com\"}" -H "X-Dev-Testing-Secret: $dev" >/dev/null
    id=$(post /workspaces "{\"name\":\"$1\",\"slug\":\"$1\"}" -H "Authorization: Bearer $member" | jq -r .data.workspace.id)
    post /dev/subscription "{\"workspaceId\":\"$id\",\"planId\":\"0123456789abcdef01234567\"}" -H "X-Dev-Testing-Secret: $dev" >/dev/null
}
key() { post /server-keys "{\"name\":\"join\",\"mode\":\"$1\",\"scopes\":[\"tokens:issue\",\"customers:write\"]}" -H "Authorization: Bearer $member" | jq -r .data.secret; }
run=$(openssl rand -hex 4)
workspace "a$run"; TRACESOURCE_TEST_KEY=$(key test); TRACESOURCE_LIVE_KEY=$(key live)
workspace "b$run"; TRACESOURCE_OTHER_KEY=$(key test)
export TRACESOURCE_TEST_KEY TRACESOURCE_LIVE_KEY TRACESOURCE_OTHER_KEY TRACESOURCE_API_URL="$base"
[ -z "${WAIT_FOR_EXPIRY:-}" ] || export TRACESOURCE_WAIT_FOR_EXPIRY=1

status=0
cd "$here/../.." && ./gradlew --max-workers=2 :mock-server:test --rerun --tests '*SdkAgainstApiTest*' || status=$?

# None of this may be in the Api's log: keys, tokens, or a partner's ids.
if grep -nE 'ts_sk_(test|live)_[A-Za-z0-9_-]{8}|eyJ[A-Za-z0-9_-]{20}|join-hotel-|join-emp-' "$work/api.log" | cut -c1-80; then
    echo "The Api's log holds a key, a token or a partner's id."; status=1
fi
exit $status
