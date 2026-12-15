@REM ===========================================================================
@REM Merqo - run every test cleanly and repeatably.
@REM
@REM   * Drops and recreates "merqo_test" so repeated full-suite runs start clean
@REM   * Backend  : JUnit 5 unit tests and Spring Boot integration tests
@REM                 against the real PostgreSQL database "merqo_test"
@REM   * Frontend : Vitest and ESLint
@REM
@REM The backend tests need a running PostgreSQL server on localhost:5432.
@REM ===========================================================================
@ECHO OFF
SETLOCAL ENABLEDELAYEDEXPANSION
cd /d "%~dp0.."

REM The pinned JDK is used here for the same reason as in run-backend.bat: the
REM google-java-format that Spotless runs needs a JDK 21, and it fails on a
REM newer one with "JCCompilationUnit does not have member field endPositions".
IF EXIST "G:\tools\jdk21\jdk-21.0.13.1+2\bin\java.exe" (
  SET "JAVA_HOME=G:\tools\jdk21\jdk-21.0.13.1+2"
  SET "PATH=!JAVA_HOME!\bin;!PATH!"
)

SET "FLYWAY_USER=postgres"
SET "FLYWAY_PASSWORD=postgres"
SET "APP_DB_USER=merqo_app"
SET "APP_DB_PASSWORD=merqo_app_local"
IF EXIST ".env" (
  FOR /F "usebackq tokens=1,* delims==" %%A IN (".env") DO (
    IF "%%A"=="FLYWAY_USER" SET "FLYWAY_USER=%%B"
    IF "%%A"=="FLYWAY_PASSWORD" SET "FLYWAY_PASSWORD=%%B"
    IF "%%A"=="TEST_FLYWAY_USER" SET "FLYWAY_USER=%%B"
    IF "%%A"=="TEST_FLYWAY_PASSWORD" SET "FLYWAY_PASSWORD=%%B"
    IF "%%A"=="TEST_DB_USER" SET "APP_DB_USER=%%B"
    IF "%%A"=="TEST_DB_PASSWORD" SET "APP_DB_PASSWORD=%%B"
  )
)

ECHO ============================================================
ECHO  Reset merqo_test database and ensure %APP_DB_USER% role
ECHO ============================================================
SET "PSQL="
IF DEFINED PGBIN (
  IF EXIST "%PGBIN%\psql.exe" SET "PSQL=%PGBIN%\psql.exe"
)
IF NOT DEFINED PSQL (
  WHERE psql >NUL 2>&1
  IF NOT ERRORLEVEL 1 SET "PSQL=psql"
)

IF DEFINED PSQL GOTO :ResetWithPsql
GOTO :ResetWithJdbc

:ResetWithPsql
SET "PGPASSWORD=!FLYWAY_PASSWORD!"
"!PSQL!" -h localhost -p 5432 -U "!FLYWAY_USER!" -d postgres -v ON_ERROR_STOP=1 -c "DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '!APP_DB_USER!') THEN EXECUTE format('CREATE ROLE %%I WITH LOGIN PASSWORD %%L NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS', '!APP_DB_USER!', '!APP_DB_PASSWORD!'); ELSE EXECUTE format('ALTER ROLE %%I WITH LOGIN PASSWORD %%L NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS', '!APP_DB_USER!', '!APP_DB_PASSWORD!'); END IF; END $$;" -c "DROP DATABASE IF EXISTS merqo_test WITH (FORCE);" -c "CREATE DATABASE merqo_test OWNER !FLYWAY_USER!;" -c "GRANT CONNECT ON DATABASE merqo_test TO !APP_DB_USER!;"
IF ERRORLEVEL 1 (
  ECHO [ERROR] Could not recreate merqo_test via psql.
  EXIT /B 1
)
SET "PGPASSWORD="
GOTO :AfterDbReset

:ResetWithJdbc
SET "PGJAR="
FOR /R "%USERPROFILE%\.m2\repository\org\postgresql\postgresql" %%F IN (postgresql-*.jar) DO (
  ECHO %%~nxF | findstr /C:"sources" /C:"javadoc" >NUL
  IF ERRORLEVEL 1 SET "PGJAR=%%F"
)
IF NOT DEFINED PGJAR (
  ECHO [ERROR] Neither psql.exe nor PostgreSQL JDBC jar was found to reset merqo_test.
  EXIT /B 1
)
SET "RESET_JAVA=%TEMP%\MerqoResetTestDb.java"
> "!RESET_JAVA!" ECHO import java.sql.*;
>> "!RESET_JAVA!" ECHO public class MerqoResetTestDb {
>> "!RESET_JAVA!" ECHO   public static void main(String[] args) throws Exception {
>> "!RESET_JAVA!" ECHO     String flyUser = args[0], flyPass = args[1], appUser = args[2], appPass = args[3];
>> "!RESET_JAVA!" ECHO     String escapedPass = appPass.replace("'", "''");
>> "!RESET_JAVA!" ECHO     try (Connection c = DriverManager.getConnection("jdbc:postgresql://localhost:5432/postgres", flyUser, flyPass);
>> "!RESET_JAVA!" ECHO          Statement s = c.createStatement()) {
>> "!RESET_JAVA!" ECHO       PreparedStatement ps = c.prepareStatement("SELECT 1 FROM pg_roles WHERE rolname = ?");
>> "!RESET_JAVA!" ECHO       ps.setString(1, appUser);
>> "!RESET_JAVA!" ECHO       if (ps.executeQuery().next() == false) {
>> "!RESET_JAVA!" ECHO         s.execute("CREATE ROLE \"" + appUser + "\" WITH LOGIN PASSWORD '" + escapedPass + "' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS");
>> "!RESET_JAVA!" ECHO       } else {
>> "!RESET_JAVA!" ECHO         s.execute("ALTER ROLE \"" + appUser + "\" WITH LOGIN PASSWORD '" + escapedPass + "' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS");
>> "!RESET_JAVA!" ECHO       }
>> "!RESET_JAVA!" ECHO       s.execute("DROP DATABASE IF EXISTS merqo_test WITH (FORCE)");
>> "!RESET_JAVA!" ECHO       s.execute("CREATE DATABASE merqo_test OWNER \"" + flyUser + "\"");
>> "!RESET_JAVA!" ECHO       s.execute("GRANT CONNECT ON DATABASE merqo_test TO \"" + appUser + "\"");
>> "!RESET_JAVA!" ECHO       System.out.println("[OK]   Recreated merqo_test cleanly for role " + appUser + ".");
>> "!RESET_JAVA!" ECHO     }
>> "!RESET_JAVA!" ECHO   }
>> "!RESET_JAVA!" ECHO }
java -cp "!PGJAR!" "!RESET_JAVA!" "!FLYWAY_USER!" "!FLYWAY_PASSWORD!" "!APP_DB_USER!" "!APP_DB_PASSWORD!"
SET "RESET_ERR=!ERRORLEVEL!"
DEL /Q "!RESET_JAVA!" >NUL 2>&1
IF NOT "!RESET_ERR!"=="0" (
  ECHO [ERROR] Could not recreate merqo_test via JDBC.
  EXIT /B 1
)

:AfterDbReset

SET "RESULT=0"

ECHO.
ECHO ============================================================
ECHO  Backend tests
ECHO ============================================================
CALL backend\mvnw.cmd -f backend\pom.xml -B clean verify
IF ERRORLEVEL 1 (
  ECHO [ERROR] The backend tests failed.
  SET "RESULT=1"
)

ECHO.
ECHO ============================================================
ECHO  Frontend tests
ECHO ============================================================
PUSHD frontend
IF NOT EXIST "node_modules" CALL npm install
CALL npm run test
IF ERRORLEVEL 1 (
  ECHO [ERROR] The frontend tests failed.
  SET "RESULT=1"
)
CALL npm run lint
IF ERRORLEVEL 1 (
  ECHO [ERROR] The frontend lint failed.
  SET "RESULT=1"
)
POPD

ECHO.
IF "%RESULT%"=="0" (
  ECHO [DONE] All tests passed.
) ELSE (
  ECHO [FAIL] Some tests failed.
)
EXIT /B %RESULT%
