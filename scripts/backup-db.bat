@REM ===========================================================================
@REM Merqo - export the database to a backup file (PostgreSQL custom format).
@REM
@REM Supabase free has no automatic backups, so this script is the safety net.
@REM It writes a binary .dump file into the "backups" folder in the repository
@REM compatible with scripts\restore-db.bat (pg_restore).
@REM
@REM Note: Uses FLYWAY_USER (owner role, bypasses tenant RLS) when defined,
@REM falling back to DB_USER. Exporting as merqo_app would return 0 rows
@REM across tenant-owned tables because RLS fails closed without app.business_id.
@REM ===========================================================================
@ECHO OFF
SETLOCAL ENABLEDELAYEDEXPANSION
cd /d "%~dp0.."

IF NOT EXIST ".env" (
  ECHO [ERROR] .env not found. Copy .env.example to .env first and fill in the values.
  EXIT /B 1
)

SET "DB_URL="
SET "MIGRATION_USER="
SET "MIGRATION_PASSWORD="
SET "APP_USER="
SET "APP_PASSWORD="

FOR /F "usebackq tokens=1,* delims==" %%A IN (".env") DO (
  SET "K=%%A"
  IF "!K!"=="DATABASE_URL" SET "DB_URL=%%B"
  IF "!K!"=="FLYWAY_USER" SET "MIGRATION_USER=%%B"
  IF "!K!"=="FLYWAY_PASSWORD" SET "MIGRATION_PASSWORD=%%B"
  IF "!K!"=="DB_USER" SET "APP_USER=%%B"
  IF "!K!"=="DB_PASSWORD" SET "APP_PASSWORD=%%B"
)

IF DEFINED MIGRATION_USER (
  SET "PG_ROLE=!MIGRATION_USER!"
  SET "PG_PASS=!MIGRATION_PASSWORD!"
) ELSE (
  SET "PG_ROLE=!APP_USER!"
  SET "PG_PASS=!APP_PASSWORD!"
)

IF NOT DEFINED PG_ROLE SET "PG_ROLE=postgres"
IF NOT DEFINED PG_PASS SET "PG_PASS=postgres"
IF NOT DEFINED DB_URL SET "DB_URL=jdbc:postgresql://localhost:5432/merqo"

ECHO "!PG_ROLE!" | findstr /I "merqo_app" >NUL
IF NOT ERRORLEVEL 1 (
  ECHO [WARN] Resolved backup user "!PG_ROLE!" is an unprivileged RLS role.
  ECHO        Set FLYWAY_USER and FLYWAY_PASSWORD in .env so pg_dump exports all tenant rows.
)

IF DEFINED PGBIN (
  SET "PGDUMP=%PGBIN%\pg_dump.exe"
) ELSE (
  SET "PGDUMP=pg_dump"
)

IF DEFINED PGBIN (
  IF NOT EXIST "%PGDUMP%" (
    ECHO [ERROR] pg_dump.exe not found at "%PGDUMP%". Check PGBIN.
    EXIT /B 1
  )
) ELSE (
  WHERE %PGDUMP% >NUL 2>&1
  IF ERRORLEVEL 1 (
    ECHO [ERROR] pg_dump.exe not found.
    ECHO         Install PostgreSQL 17 and add its bin folder to PATH, or set PGBIN.
    EXIT /B 1
  )
)

REM ---- Parse host, port, and database name reliably from JDBC URL -----------
SET "HOST="
SET "PORT="
SET "DBNAME="
SET "STAMP="
FOR /F "tokens=1,2,3,4 delims=|" %%A IN ('powershell -NoProfile -Command "$u = $env:DB_URL.Trim().Trim([char]34).Trim([char]39); if ($u -match '^jdbc:') { $u = $u.Substring(5) }; try { $uri = [Uri]$u; $h = $uri.Host; $p = if ($uri.Port -gt 0) { $uri.Port } else { 5432 }; $d = $uri.AbsolutePath.TrimStart('/'); if (-not $d) { $d = 'postgres' }; $t = Get-Date -Format 'yyyyMMdd-HHmm'; Write-Output ($h + '|' + $p + '|' + $d + '|' + $t) } catch { exit 1 }"') DO (
  SET "HOST=%%A"
  SET "PORT=%%B"
  SET "DBNAME=%%C"
  SET "STAMP=%%D"
)

IF NOT DEFINED HOST (
  ECHO [ERROR] Could not parse DATABASE_URL from .env. Expected format: jdbc:postgresql://host:port/dbname
  EXIT /B 1
)

IF NOT EXIST "backups" MKDIR "backups"
SET "BACKUPFILE=backups\merqo-%STAMP%.dump"

ECHO [INFO] Exporting schema "public" of database "!DBNAME!" from "!HOST!:!PORT!" as "!PG_ROLE!" ...
ECHO [INFO] Target file: %BACKUPFILE%

SET "PGPASSWORD=!PG_PASS!"
"%PGDUMP%" -h "!HOST!" -p "!PORT!" -U "!PG_ROLE!" -d "!DBNAME!" -F c -Z 6 -n public --no-owner --no-privileges -f "%BACKUPFILE%"
SET "DUMP_ERR=!ERRORLEVEL!"
SET "PGPASSWORD="

IF NOT "!DUMP_ERR!"=="0" (
  ECHO [ERROR] The export failed ^(exit code !DUMP_ERR!^).
  IF EXIST "%BACKUPFILE%" DEL /Q "%BACKUPFILE%" >NUL 2>&1
  EXIT /B 1
)

ECHO.
ECHO [DONE] Backup written to %BACKUPFILE%
EXIT /B 0
