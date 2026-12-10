#!/bin/sh
# Writes Netlify's _redirects file so /api, /login, /logout ... go to the backend.
set -e
API="${METERFLOW_API_URL:?Set METERFLOW_API_URL in Netlify to your Render URL, e.g. https://meterflow.onrender.com}"
API="${API%/}"
OUT=src/main/resources/static/_redirects
cat > "$OUT" <<EOR
/api/*            $API/api/:splat            200!
/login            $API/login                 200!
/logout           $API/logout                200!
/demo/*           $API/demo/:splat           200!
/swagger-ui.html  $API/swagger-ui.html       200!
/swagger-ui/*     $API/swagger-ui/:splat     200!
/v3/*             $API/v3/:splat             200!
/actuator/*       $API/actuator/:splat       200!
EOR
echo "Netlify: API calls are forwarded to $API"
cat "$OUT"
