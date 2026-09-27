# Gateway CORS smoke

Requires Python 3 standard library, a running Nginx Gateway and Core. This test
does not create accounts or business data, use credentials, or call Gemini.

```powershell
python infrastructure/nginx/tests/cors_smoke.py http://127.0.0.1:18081
```

The target Core must allow `http://localhost:5173` in `CORS_ALLOWED_ORIGINS` and
must not allow `https://cors-test.invalid`. Point the command at a test Gateway
using either `nginx.conf` or `nginx.prod.conf`; do not assume editing the bind-mounted
file reloads an already running Nginx process.

The five tests cover duplicate origins, explicit authorization headers in four
preflight routes (including PATCH), denied origins, a CORS-readable 401, and a
native request without Origin. They verify real HTTP headers, not a browser UI.
Core owns CORS for Core routes; its configured allowlist is not duplicated in
Nginx. Existing direct-AI route behavior is unchanged and is outside this suite.

Use `nginx -t` before reloading the intended Gateway. Gateway-generated errors
(for example infrastructure rate limits or an unavailable upstream) do not pass
through Core's CORS filter; FE must also handle generic network/CORS failures.
