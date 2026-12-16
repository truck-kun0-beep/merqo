@REM ===========================================================================
@REM Merqo - restore the database from a custom-format backup file (.dump).
@REM
@REM Usage:
@REM   scripts\restore-db.bat backups\merqo-20261120-1200.dump
@REM
@REM The restore replaces the contents of schema "public" in the database written
@REM in .env. WARNING: everything in that schema is lost.
@REM
@REM Note: Uses FLYWAY_USER (owner role) when defined, falling back to DB_USER.
@REM ===========================================================================
@ECHO OFF
SETLOCAL ENABLEDELAYEDEXPANSION
cd /d "%~dp0.."

IF "%~1"=="" (
  ECHO [ERROR] Usage: scripts\restore-db.bat ^<backup-file^>
  EXIT /B 1
)

IF NOT EXIST "%~1" (
  ECHO [ERROR] The backup file "%~1" does not exist.
  EXIT /B 1
)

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

IF DEFINED PGBIN (
  SET "PG_RESTORE=%PGBIN%\pg_restore.exe"
) ELSE (
  SET "PG_RESTORE=pg_restore"
)

IF DEFINED PGBIN (
  IF NOT EXIST "%PG_RESTORE%" (
    ECHO [ERROR] pg_restore.exe not found at "%PG_RESTORE%". Check PGBIN.
    EXIT /B 1
  )
) ELSE (
  WHERE %PG_RESTORE% >NUL 2>&1
  IF ERRORLEVEL 1 (
    ECHO [ERROR] pg_restore.exe not found.
    ECHO         Install PostgreSQL 17 and add its bin folder to PATH, or set PGBIN.
    EXIT /B 1
  )
)

REM ---- Verify backup file is PostgreSQL custom archive format ("PGDMP") ----
powershell -NoProfile -Command "$fs = [System.IO.File]::OpenRead($args[0]); try { $buf = New-Object byte[] 5; $n = $fs.Read($buf, 0, 5); $sig = [System.Text.Encoding]::ASCII.GetString($buf, 0, $n); if ($sig -ne 'PGDMP') { exit 2 } } finally { $fs.Dispose() }" "%~1"
IF ERRORLEVEL 2 (
  ECHO [ERROR] "%~1" is not a PostgreSQL custom-format archive ^(PGDMP header missing^).
  ECHO         If it is an older plain-SQL dump, restore it with psql -f "%~1".
  EXIT /B 1
)

REM ---- Parse host, port, and database name reliably from JDBC URL -----------
SET "HOST="
SET "PORT="
SET "DBNAME="
FOR /F "tokens=1,2,3 delims=|" %%A IN ('powershell -NoProfile -Command "$u = $env:DB_URL.Trim().Trim([char]34).Trim([char]39); if ($u -match '^jdbc:') { $u = $u.Substring(5) }; try { $uri = [Uri]$u; $h = $uri.Host; $p = if ($uri.Port -gt 0) { $uri.Port } else { 5432 }; $d = $uri.AbsolutePath.TrimStart('/'); if (-not $d) { $d = 'postgres' }; Write-Output ($h + '|' + $p + '|' + $d) } catch { exit 1 }"') DO (
  SET "HOST=%%A"
  SET "PORT=%%B"
  SET "DBNAME=%%C"
)

IF NOT DEFINED HOST (
  ECHO [ERROR] Could not parse DATABASE_URL from .env. Expected format: jdbc:postgresql://host:port/dbname
  EXIT /B 1
)

ECHO [WARN] This replaces schema "public" in database "!DBNAME!" on "!HOST!:!PORT!" as "!PG_ROLE!".
SET /P "ANSWER=Type YES to continue: "
IF /I NOT "%ANSWER%"=="YES" (
  ECHO [INFO] Cancelled.
  EXIT /B 0
)

SET "PGPASSWORD=!PG_PASS!"
"%PG_RESTORE%" -h "!HOST!" -p "!PORT!" -U "!PG_ROLE!" -d "!DBNAME!" --clean --if-exists --no-owner --no-privileges -n public "%~1"
SET "RESTORE_ERR=!ERRORLEVEL!"
SET "PGPASSWORD="

IF NOT "!RESTORE_ERR!"=="0" (
  ECHO [ERROR] The restore failed ^(exit code !RESTORE_ERR!^).
  EXIT /B 1
)

ECHO.
ECHO [DONE] The database was restored from %~1
EXIT /B 0
