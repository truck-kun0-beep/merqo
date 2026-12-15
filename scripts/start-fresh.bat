@REM ===========================================================================
@REM Merqo - start a clean local backend against a fresh empty "merqo_fresh" DB.
@REM
@REM   * Drops & recreates "merqo_fresh" on localhost:5432
@REM   * Boots DEMO_MODE=false with INITIAL_OWNER_USERNAME=owner
@REM     INITIAL_OWNER_PASSWORD=a-long-local-test-password-1
@REM   * Enables mock courier, payment, and website modes
@REM   * Stop & clean up with scripts\stop-fresh.bat
@REM ===========================================================================
@ECHO OFF
SETLOCAL ENABLEDELAYEDEXPANSION
cd /d "%~dp0.."

IF EXIST "G:\tools\jdk21\jdk-21.0.13.1+2\bin\java.exe" (
  SET "JAVA_HOME=G:\tools\jdk21\jdk-21.0.13.1+2"
  SET "PATH=!JAVA_HOME!\bin;!PATH!"
)

SET "FLYWAY_USER=postgres"
SET "FLYWAY_PASSWORD=postgres"
IF EXIST ".env" (
  FOR /F "usebackq tokens=1,* delims==" %%A IN (".env") DO (
    IF "%%A"=="FLYWAY_USER" SET "FLYWAY_USER=%%B"
    IF "%%A"=="FLYWAY_PASSWORD" SET "FLYWAY_PASSWORD=%%B"
  )
)

ECHO ============================================================
ECHO  Creating empty local database: merqo_fresh
ECHO ============================================================
SET "PSQL="
IF DEFINED PGBIN (
  IF EXIST "%PGBIN%\psql.exe" SET "PSQL=%PGBIN%\psql.exe"
)
IF NOT DEFINED PSQL (
  WHERE psql >NUL 2>&1
  IF NOT ERRORLEVEL 1 SET "PSQL=psql"
)

IF DEFINED PSQL (
  SET "PGPASSWORD=!FLYWAY_PASSWORD!"
  "!PSQL!" -h localhost -p 5432 -U "!FLYWAY_USER!" -d postgres -v ON_ERROR_STOP=1 -c "DROP DATABASE IF EXISTS merqo_fresh WITH (FORCE);" -c "CREATE DATABASE merqo_fresh OWNER !FLYWAY_USER!;"
  IF ERRORLEVEL 1 (
    ECHO [ERROR] Could not recreate merqo_fresh via psql. Is PostgreSQL running on 5432?
    EXIT /B 1
  )
  SET "PGPASSWORD="
) ELSE (
  SET "PGJAR="
  FOR /R "%USERPROFILE%\.m2\repository\org\postgresql\postgresql" %%F IN (postgresql-*.jar) DO (
    ECHO %%~nxF | findstr /C:"sources" /C:"javadoc" >NUL
    IF ERRORLEVEL 1 SET "PGJAR=%%F"
  )
  IF NOT DEFINED PGJAR (
    ECHO [ERROR] Neither psql.exe nor PostgreSQL JDBC jar was found to create merqo_fresh.
    EXIT /B 1
  )
  SET "RESET_JAVA=%TEMP%\MerqoCreateFreshDb.java"
  (
    ECHO import java.sql.Connection;
    ECHO import java.sql.DriverManager;
    ECHO import java.sql.Statement;
    ECHO public class MerqoCreateFreshDb {
    ECHO   public static void main^(String[] args^) throws Exception {
    ECHO     try ^(Connection c = DriverManager.getConnection^("jdbc:postgresql://localhost:5432/postgres", args[0], args[1]^);
    ECHO          Statement s = c.createStatement^(^)^) {
    ECHO       s.execute^("DROP DATABASE IF EXISTS merqo_fresh WITH (FORCE)"^);
    ECHO       s.execute^("CREATE DATABASE merqo_fresh OWNER \"" + args[0] + "\""^);
    ECHO       System.out.println^("[OK]   Created fresh database merqo_fresh."^);
    ECHO     }
    ECHO   }
    ECHO }
  ) > "!RESET_JAVA!"
  java -cp "!PGJAR!" "!RESET_JAVA!" "!FLYWAY_USER!" "!FLYWAY_PASSWORD!"
  SET "RESET_ERR=!ERRORLEVEL!"
  DEL /Q "!RESET_JAVA!" >NUL 2>&1
  IF NOT "!RESET_ERR!"=="0" (
    ECHO [ERROR] Could not create merqo_fresh via JDBC. Is PostgreSQL running on 5432?
    EXIT /B 1
  )
)

IF NOT EXIST "backend\target\merqo-backend-0.0.1-SNAPSHOT.jar" (
  ECHO [INFO] Building backend jar ...
  CALL backend\mvnw.cmd -f backend\pom.xml -o -B -DskipTests package
  IF ERRORLEVEL 1 (
    ECHO [ERROR] Backend build failed.
    EXIT /B 1
  )
)

SET "SPRING_PROFILES_ACTIVE=dev"
SET "SERVER_PORT=8080"
SET "DATABASE_URL=jdbc:postgresql://localhost:5432/merqo_fresh"
SET "DEMO_MODE=false"
SET "INITIAL_OWNER_USERNAME=owner"
SET "INITIAL_OWNER_EMAIL=owner@fresh.local"
SET "INITIAL_OWNER_PASSWORD=a-long-local-test-password-1"
SET "COURIER_MODE=mock"
SET "PAYMENT_MODE=mock"
SET "WEBSITE_MODE=mock"

ECHO.
ECHO [INFO] Starting Merqo backend against merqo_fresh (DEMO_MODE=false) on port 8080 ...
START "Merqo fresh backend" cmd /k java -jar backend\target\merqo-backend-0.0.1-SNAPSHOT.jar

ECHO.
ECHO [INFO] Waiting for http://localhost:8080/api/v1/health/ping ...
powershell -NoProfile -Command "$d=(Get-Date).AddSeconds(90); while((Get-Date)-lt $d){ try{ $r=Invoke-WebRequest -Uri 'http://localhost:8080/api/v1/health/ping' -UseBasicParsing -TimeoutSec 2; if($r.StatusCode -eq 200){ exit 0 } } catch {}; Start-Sleep -Seconds 1 }; exit 1"
IF ERRORLEVEL 1 (
  ECHO [WARN] Backend did not answer /health/ping within 90s. Check the "Merqo fresh backend" window.
) ELSE (
  ECHO [OK]   Fresh backend is UP on http://localhost:8080
)

ECHO.
ECHO ============================================================
ECHO  Merqo Fresh Mode Ready
ECHO ============================================================
ECHO   Backend API : http://localhost:8080
ECHO   Frontend UI : start "cd frontend && npm run dev" and open http://localhost:5173
ECHO   Owner login : username = owner
ECHO                 password = a-long-local-test-password-1 (change forced on sign-in)
ECHO   Smoke check : powershell -ExecutionPolicy Bypass -File scripts\smoke-fresh.ps1
ECHO   Stop and drop : scripts\stop-fresh.bat
ECHO ============================================================
EXIT /B 0
