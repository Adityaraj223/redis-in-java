# Deploy JRedis Studio to Vercel

Vercel hosts the static dashboard and two Node.js gateway functions. The Java database remains a separate persistent service: Vercel Functions are not an always-running TCP database host, and a serverless function's memory/filesystem is not JRedis storage. The existing native Java workflow still works.

```mermaid
flowchart LR
  Browser[Browser dashboard + password] -->|HTTPS| Vercel[Vercel static UI + authenticated Node gateway]
  Vercel -->|HTTPS + Bearer password| Caddy[Backend HTTPS reverse proxy]
  Caddy -->|loopback HTTP| Java[Java admin API + database engine]
  Java --> Disk[Persistent snapshot + journal directory]
```

## 1. Run the Java backend on a persistent host

Use a host with Java 21, persistent disk and a public domain with HTTPS. Do not use the laptop's localhost URL as the Vercel backend: Vercel's localhost refers to its own runtime.

Build with Maven and start the executable server JAR. Configure a strong random administrator password by setting its SHA-256 hex digest in `JREDIS_PASSWORD_SHA256`. Keep `JREDIS_ADMIN_PORT=8080` and its loopback binding. Set `JREDIS_DATA` to the host's persistent data directory. Run it under a service supervisor for restarts.

PowerShell example for generating the digest without committing a plaintext password:

```powershell
$secret = Read-Host 'Strong database password' -MaskInput
$digest = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData([Text.Encoding]::UTF8.GetBytes($secret))).ToLowerInvariant()
$env:JREDIS_PASSWORD_SHA256 = $digest
Remove-Variable secret
./scripts/run.ps1 server
```

Place an HTTPS reverse proxy on the same backend host. `deploy/Caddyfile.example` demonstrates the required Host header: substitute your real DNS hostname, configure DNS to the host, and run Caddy using that configuration. Keep the Java admin port and raw TCP port behind the host firewall. The gateway communicates through HTTPS, not the raw TCP port. Backend authentication remains enabled.

Do not use the existing Docker image's defaults as-is for this gateway: it disables the admin listener. The documented native Java service plus same-host reverse proxy avoids exposing that listener directly.

## 2. Import the GitHub project into Vercel

Import `Adityaraj223/redis-in-java` and leave Root Directory at the repository root. `vercel.json` configures:

| Setting | Value |
|---|---|
| Framework | Other |
| Node.js | 22.x |
| Build command | `npm run build` |
| Output directory | `vercel-public` |
| Functions | `/api/status` and `/api/command` |

The build copies only index.html, style.css and app.js from the existing dashboard. No Maven build or Java runtime is required on Vercel. The functions use Node built-ins and have no npm runtime dependencies.

## 3. Set server-side Vercel environment variables

| Variable | Value |
|---|---|
| `JREDIS_BACKEND_URL` | Your final HTTPS backend origin, e.g. `https://database.example.com`, without a path/query/credentials |
| `JREDIS_DASHBOARD_PASSWORD_SHA256` | The same SHA-256 hex digest configured as the Java administrator password |

Set these for the desired Production and Preview environments, then redeploy. Do not use a `NEXT_PUBLIC_`/`VITE_` prefix; nothing secret belongs in browser assets. The dashboard requests the password and keeps it only in the tab's memory. Both the Vercel gateway and Java backend authenticate it. No plaintext secret is committed or embedded into the static output.

Without configuration, the site still builds and displays an explicit setup panel. It does not fabricate data or pretend to be connected. After changing variables, redeploy and reload the page.

## 4. Verify the deployment

1. Open the Vercel URL and enter the administrator password.
2. Confirm Connected and live backend metrics. The connection label says Remote JRedis.
3. In Data explorer choose db1, create a string, retrieve it from the terminal, and update it.
4. Check the same key through the Java CLI on the backend.
5. Restart the backend and confirm persistence recovery.
6. Confirm a wrong password is rejected. Do not share the administrator password in a public portfolio demo.

The gateway supports request/reply administration, not raw TCP, streaming subscriptions or connection-scoped transactions. Use the Java SDK/CLI directly for those operations. Request size is capped at 1 MiB, response size at 3 MiB, with a 10-second upstream timeout and no automatic retries. A timed-out write may have executed: inspect the key before retrying.

## Local checks

```sh
npm ci
npm test
npm run build
```

Node tests cover configuration, authentication, byte-preserving request forwarding, database selection, origin rejection, request/response limits, redirects, error handling and no retries. Java tests remain separate (`mvn verify`). CI runs both suites. These checks do not constitute a live Vercel deployment; that additionally requires the configured backend and Vercel project.

Gateway logs do not print passwords or backend error details. SHA-256 is not a password-stretching KDF; use a high-entropy secret. The gateway does not provide a distributed brute-force limiter, per-user accounts or per-database tenancy. Use Vercel access protection and platform/network rate limits appropriate to your deployment. HTTPS termination and backend process management are responsibilities of the backend host.

References: [Vercel runtimes](https://vercel.com/docs/functions/runtimes), [project configuration](https://vercel.com/docs/project-configuration/vercel-json).
