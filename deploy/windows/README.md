# Windows Server 2022 deployment (jar, HTTP)

## 1. Build the jar (dev machine)

```
./gradlew bootJar
```

Use `build/libs/tms-backend-0.0.1-SNAPSHOT.jar`, not the `-plain.jar`.

## 2. Copy to the server

Put these files together in one folder on the server, for example `C:\tms-setup\`:

```
install.ps1
update.ps1
common.ps1
tms-backend-0.0.1-SNAPSHOT.jar
```

If the server has **no internet access**, also create `C:\tms-setup\installers\` and put these in it:

| File | Download from |
|---|---|
| `OpenJDK21U-jre_x64_windows_hotspot_*.msi` | https://adoptium.net/temurin/releases/?version=21 (JRE, Windows x64, .msi) |
| `postgresql-18.*-windows-x64.exe` | https://www.enterprisedb.com/downloads/postgres-postgresql-downloads |
| `WinSW-x64.exe` | https://github.com/winsw/winsw/releases/tag/v2.12.0 |

## 3. Install (once)

Open **PowerShell as Administrator**:

```powershell
cd C:\tms-setup
powershell -ExecutionPolicy Bypass -File .\install.ps1 -CorsAllowedOrigins "http://<frontend-host>"
# offline server: add  -InstallersDir .\installers
# different port:  add  -Port 9090
# IT-managed Postgres: add  -ExternalDatabase -DbUrl jdbc:postgresql://<host>:5432/tms -DbUser tms -DbPassword <pwd>
```

`-CorsAllowedOrigins` is the URL users type in the browser to open the **frontend**, for example
`http://192.168.1.50` or `http://192.168.1.50:5173`. Separate several values with commas.

The script:

1. Installs Java 21 LTS and PostgreSQL 18.
2. Creates the `tms` database and user.
3. Generates the secrets.
4. Registers the **`tms-backend`** Windows service. It starts on boot and restarts if it crashes.
5. Opens the firewall port.
6. Prints the API URL, the admin password and the gateway ingest key.

You can run it again safely. Run it again to change the port or the CORS origins.

**Back up `C:\tms\config\settings.json`.** It holds every password and secret.
`MAIL_ENCRYPTION_SECRET` must never change: if it does, the saved SMTP passwords can't be decrypted.

## 4. Deploy a new version

Copy the new jar next to `update.ps1`, delete the old jar from that folder, then run:

```powershell
powershell -ExecutionPolicy Bypass -File .\update.ps1
```

It backs up the database to `C:\tms\backups\db\` and the old jar to `C:\tms\app\backups\`, swaps
the jar, restarts the service and checks that the app comes up. If the app doesn't start, it prints
the rollback commands.

## Day to day

| Task | Command |
|---|---|
| Status | `Get-Service tms-backend` |
| Restart | `Restart-Service tms-backend` |
| Logs | `C:\tms\logs\tms-backend.out.log` (also `.err.log`) |
| Follow log live | `Get-Content C:\tms\logs\tms-backend.out.log -Tail 50 -Wait` |

## Layout

```
C:\tms\app\tms-backend.jar        running jar
C:\tms\app\backups\               previous jars (last 10)
C:\tms\service\                   WinSW wrapper + XML (contains secrets, admin-only)
C:\tms\config\settings.json       all generated passwords/secrets (admin-only)
C:\tms\logs\                      app logs (rolled at 10 MB, 10 kept)
C:\tms\backups\db\                pg_dump before each update (last 10)
```

## Frontend (IIS, same server)

1. On the dev machine, in the `tms` frontend project:
   ```
   npm run build
   ```
   This uses `.env.production` (`VITE_API_BASE_URL=http://172.16.146.32:8080`).
2. Copy the generated `dist` folder to `C:\tms-setup\dist` on the server, next to `install-frontend.ps1`.
3. In PowerShell as Administrator:
   ```powershell
   cd C:\tms-setup
   Get-ChildItem -Recurse | Unblock-File
   powershell -ExecutionPolicy Bypass -File .\install-frontend.ps1
   ```
   It installs IIS and URL Rewrite, publishes the site on port 80, and stops the built-in
   "Default Web Site" because it also uses port 80.
4. Allow the frontend in the backend's CORS setting:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\install.ps1 -CorsAllowedOrigins "http://172.16.146.32"
   ```

To deploy a new frontend build, replace `C:\tms-setup\dist` and run `install-frontend.ps1` again.
The previous version is zipped to `C:\tms\backups\frontend\`.

## Modbus gateway (same server)

The browser calls the gateway directly, so the frontend is built with
`VITE_MODBUS_GATEWAY_URL=http://172.16.146.32:4000` (in `tms/.env.production`).

1. On the dev machine:
   ```
   cd tms/server
   npm run build
   ```
2. On the server, create `C:\tms-setup\gateway\` and copy into it from `tms/server`:
   `dist\` (whole folder), `package.json`, `package-lock.json`. Don't copy `node_modules`.
3. Check the server can reach each Modbus device: `Test-NetConnection <device-ip> -Port 502`
4. In PowerShell as Administrator (after `install.ps1`):
   ```powershell
   cd C:\tms-setup
   Get-ChildItem -Recurse | Unblock-File
   powershell -ExecutionPolicy Bypass -File .\install-gateway.ps1
   ```
   It installs Node.js 24 LTS and registers the **`tms-gateway`** service on port 4000. The
   ingest key is read from `C:\tms\config\settings.json` automatically.
5. In the website, open Settings, enter the devices and click Connect.

To update the gateway, replace `C:\tms-setup\gateway` with a new build and run the script again.
The device configuration (`C:\tms\gateway\data`) is kept.

| Task | Command |
|---|---|
| Status | `Get-Service tms-gateway` |
| Restart | `Restart-Service tms-gateway` |
| Logs | `C:\tms\logs\gateway\` |
