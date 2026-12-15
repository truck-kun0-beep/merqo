@REM ===========================================================================
@REM Merqo - stop the fresh-start backend and drop merqo_fresh after confirmation.
@REM Usage: scripts\stop-fresh.bat [-y]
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

ECHO [INFO] Stopping any Merqo backend listening on port 8080 ...
TASKKILL /FI "WINDOWTITLE eq Merqo fresh backend*" /F >NUL 2>&1
FOR /F "tokens=5" %%I IN ('netstat -ano ^| findstr /R /C:":8080 .*LISTENING"') DO (
  ECHO [INFO] Stopping PID %%I on port 8080 ...
  TASKKILL /F /PID %%I >NUL 2>&1
)

SET "DO_DROP=N"
IF /I "%~1"=="-y" SET "DO_DROP=Y"
IF /I "%~1"=="--yes" SET "DO_DROP=Y"

IF NOT "!DO_DROP!"=="Y" (
  SET /P CONFIRM=Drop local database "merqo_fresh"? Type YES to confirm: 
  IF /I "!CONFIRM!"=="YES" SET "DO_DROP=Y"
  IF /I "!CONFIRM!"=="Y" SET "DO_DROP=Y"
)

IF NOT "!DO_DROP!"=="Y" (
  ECHO [INFO] Skipped dropping merqo_fresh. Backend stopped.
  EXIT /B 0
)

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
  "!PSQL!" -h localhost -p 5432 -U "!FLYWAY_USER!" -d postgres -v ON_ERROR_STOP=1 -c "DROP DATABASE IF EXISTS merqo_fresh WITH (FORCE);"
  IF ERRORLEVEL 1 (
    ECHO [ERROR] Could not drop merqo_fresh via psql.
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
    ECHO [ERROR] Neither psql.exe nor PostgreSQL JDBC jar was found to drop merqo_fresh.
    EXIT /B 1
  )
  SET "DROP_JAVA=%TEMP%\MerqoDropFreshDb.java"
  (
    ECHO import java.sql.Connection;
    ECHO import java.sql.DriverManager;
    ECHO import java.sql.Statement;
    ECHO public class MerqoDropFreshDb {
    ECHO   public static void main^(String[] args^) throws Exception {
    ECHO     try ^(Connection c = DriverManager.getConnection^("jdbc:postgresql://localhost:5432/postgres", args[0], args[1]^);
    ECHO          Statement s = c.createStatement^(^)^) {
    ECHO       s.execute^("DROP DATABASE IF EXISTS merqo_fresh WITH (FORCE)"^);
    ECHO       System.out.println^("[OK]   Dropped database merqo_fresh."^);
    ECHO     }
    ECHO   }
    ECHO }
  ) > "!DROP_JAVA!"
  java -cp "!PGJAR!" "!DROP_JAVA!" "!FLYWAY_USER!" "!FLYWAY_PASSWORD!"
  SET "DROP_ERR=!ERRORLEVEL!"
  DEL /Q "!DROP_JAVA!" >NUL 2>&1
  IF NOT "!DROP_ERR!"=="0" (
    ECHO [ERROR] Could not drop merqo_fresh via JDBC.
    EXIT /B 1
  )
)

ECHO [DONE] Fresh backend stopped and merqo_fresh dropped.
EXIT /B 0
