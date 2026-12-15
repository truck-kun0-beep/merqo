@REM ===========================================================================
@REM Merqo - create the local PostgreSQL databases and split roles.
@REM
@REM   * Migration role (owner): FLYWAY_USER (default postgres)
@REM   * App role (no BYPASSRLS): DB_USER (default merqo_app)
@REM   * Databases: "merqo" (development) and "merqo_test" (tests)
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
SET "DB_USER=merqo_app"
SET "DB_PASSWORD=merqo_app_local"
IF EXIST ".env" (
  FOR /F "usebackq tokens=1,* delims==" %%A IN (".env") DO (
    IF "%%A"=="FLYWAY_USER" SET "FLYWAY_USER=%%B"
    IF "%%A"=="FLYWAY_PASSWORD" SET "FLYWAY_PASSWORD=%%B"
    IF "%%A"=="DB_USER" SET "DB_USER=%%B"
    IF "%%A"=="DB_PASSWORD" SET "DB_PASSWORD=%%B"
  )
)

ECHO [INFO] Configuring migration role (%FLYWAY_USER%), app role (%DB_USER%), and databases...

SET "PSQL="
IF DEFINED PGBIN (
  IF EXIST "%PGBIN%\psql.exe" SET "PSQL=%PGBIN%\psql.exe"
)
IF NOT DEFINED PSQL (
  WHERE psql >NUL 2>&1
  IF NOT ERRORLEVEL 1 SET "PSQL=psql"
)

IF DEFINED PSQL GOTO :SetupWithPsql
GOTO :SetupWithJdbc

:SetupWithPsql
SET "PGPASSWORD=!FLYWAY_PASSWORD!"
"!PSQL!" -h localhost -p 5432 -U "!FLYWAY_USER!" -d postgres -v ON_ERROR_STOP=1 -c "DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '!DB_USER!') THEN EXECUTE format('CREATE ROLE %%I WITH LOGIN PASSWORD %%L NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS', '!DB_USER!', '!DB_PASSWORD!'); ELSE EXECUTE format('ALTER ROLE %%I WITH LOGIN PASSWORD %%L NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS', '!DB_USER!', '!DB_PASSWORD!'); END IF; END $$;" >NUL
IF ERRORLEVEL 1 (
  ECHO [ERROR] Could not create or update role !DB_USER!.
  EXIT /B 1
)
FOR %%D IN (merqo merqo_test) DO (
  "!PSQL!" -h localhost -p 5432 -U "!FLYWAY_USER!" -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='%%D'" | findstr /C:"1" >NUL
  IF ERRORLEVEL 1 (
    "!PSQL!" -h localhost -p 5432 -U "!FLYWAY_USER!" -d postgres -v ON_ERROR_STOP=1 -c "CREATE DATABASE %%D OWNER !FLYWAY_USER!;" >NUL
    IF ERRORLEVEL 1 (
      ECHO [ERROR] Could not create database %%D.
      EXIT /B 1
    )
    ECHO [OK]   Created database %%D
  ) ELSE (
    ECHO [OK]   Database %%D already exists
  )
  "!PSQL!" -h localhost -p 5432 -U "!FLYWAY_USER!" -d %%D -v ON_ERROR_STOP=1 -c "GRANT CONNECT ON DATABASE %%D TO !DB_USER!; GRANT USAGE ON SCHEMA public TO !DB_USER!;" >NUL
)
SET "PGPASSWORD="
GOTO :SetupDone

:SetupWithJdbc
SET "PGJAR="
FOR /R "%USERPROFILE%\.m2\repository\org\postgresql\postgresql" %%F IN (postgresql-*.jar) DO (
  ECHO %%~nxF | findstr /C:"sources" /C:"javadoc" >NUL
  IF ERRORLEVEL 1 SET "PGJAR=%%F"
)
IF NOT DEFINED PGJAR (
  ECHO [ERROR] Neither psql.exe nor PostgreSQL JDBC jar was found to configure PostgreSQL.
  EXIT /B 1
)
SET "SETUP_JAVA=%TEMP%\MerqoSetupDb.java"
> "!SETUP_JAVA!" ECHO import java.sql.*;
>> "!SETUP_JAVA!" ECHO public class MerqoSetupDb {
>> "!SETUP_JAVA!" ECHO   public static void main(String[] args) throws Exception {
>> "!SETUP_JAVA!" ECHO     String flyUser = args[0], flyPass = args[1], appUser = args[2], appPass = args[3];
>> "!SETUP_JAVA!" ECHO     String escapedPass = appPass.replace("'", "''");
>> "!SETUP_JAVA!" ECHO     try (Connection c = DriverManager.getConnection("jdbc:postgresql://localhost:5432/postgres", flyUser, flyPass);
>> "!SETUP_JAVA!" ECHO          Statement s = c.createStatement()) {
>> "!SETUP_JAVA!" ECHO       PreparedStatement ps = c.prepareStatement("SELECT 1 FROM pg_roles WHERE rolname = ?");
>> "!SETUP_JAVA!" ECHO       ps.setString(1, appUser);
>> "!SETUP_JAVA!" ECHO       if (ps.executeQuery().next() == false) {
>> "!SETUP_JAVA!" ECHO         s.execute("CREATE ROLE \"" + appUser + "\" WITH LOGIN PASSWORD '" + escapedPass + "' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS");
>> "!SETUP_JAVA!" ECHO       } else {
>> "!SETUP_JAVA!" ECHO         s.execute("ALTER ROLE \"" + appUser + "\" WITH LOGIN PASSWORD '" + escapedPass + "' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS");
>> "!SETUP_JAVA!" ECHO       }
>> "!SETUP_JAVA!" ECHO       for (String db : new String[]{"merqo", "merqo_test"}) {
>> "!SETUP_JAVA!" ECHO         ResultSet rs = s.executeQuery("SELECT 1 FROM pg_database WHERE datname='" + db + "'");
>> "!SETUP_JAVA!" ECHO         if (rs.next() == false) {
>> "!SETUP_JAVA!" ECHO           s.execute("CREATE DATABASE " + db + " OWNER \"" + flyUser + "\"");
>> "!SETUP_JAVA!" ECHO           System.out.println("[OK]   Created database " + db);
>> "!SETUP_JAVA!" ECHO         } else {
>> "!SETUP_JAVA!" ECHO           System.out.println("[OK]   Database " + db + " already exists");
>> "!SETUP_JAVA!" ECHO         }
>> "!SETUP_JAVA!" ECHO         s.execute("GRANT CONNECT ON DATABASE " + db + " TO \"" + appUser + "\"");
>> "!SETUP_JAVA!" ECHO       }
>> "!SETUP_JAVA!" ECHO     }
>> "!SETUP_JAVA!" ECHO     for (String db : new String[]{"merqo", "merqo_test"}) {
>> "!SETUP_JAVA!" ECHO       try (Connection dc = DriverManager.getConnection("jdbc:postgresql://localhost:5432/" + db, flyUser, flyPass);
>> "!SETUP_JAVA!" ECHO            Statement ds = dc.createStatement()) {
>> "!SETUP_JAVA!" ECHO         ds.execute("GRANT USAGE ON SCHEMA public TO \"" + appUser + "\"");
>> "!SETUP_JAVA!" ECHO       }
>> "!SETUP_JAVA!" ECHO     }
>> "!SETUP_JAVA!" ECHO     System.out.println("[OK]   Role " + appUser + " configured.");
>> "!SETUP_JAVA!" ECHO   }
>> "!SETUP_JAVA!" ECHO }
java -cp "!PGJAR!" "!SETUP_JAVA!" "!FLYWAY_USER!" "!FLYWAY_PASSWORD!" "!DB_USER!" "!DB_PASSWORD!"
SET "SETUP_ERR=!ERRORLEVEL!"
DEL /Q "!SETUP_JAVA!" >NUL 2>&1
IF NOT "!SETUP_ERR!"=="0" (
  ECHO [ERROR] Could not configure databases and roles via JDBC.
  EXIT /B 1
)

:SetupDone
ECHO.
ECHO [DONE] Databases and roles are ready. Run scripts\start-all.bat to start Merqo.
EXIT /B 0
