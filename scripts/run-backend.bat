@echo off
setlocal
set "PROJECT_ROOT=%~dp0..\"

rem Prefer the bundled toolchain (.tools/ is gitignored, so it only exists on the developer machine).
rem Fall back to java + mvn from PATH: people who download the zip have no .tools.
rem Note: do NOT write call "%MVN%" with a bare name - cmd does not search PATH for quoted
rem relative names, it fails with "system cannot find the path specified".

set "BUNDLED_MVN=%PROJECT_ROOT%.tools\maven\bin\mvn.cmd"
cd /d "%PROJECT_ROOT%fitness-backend"

if exist "%BUNDLED_MVN%" (
  set "JAVA_HOME=%PROJECT_ROOT%.tools\jdk-17"
  set "PATH=%JAVA_HOME%\bin;%PROJECT_ROOT%.tools\maven\bin;%PATH%"
  echo [FitChain] Using bundled JDK 17 and Maven.
  echo [FitChain] Backend starting at http://localhost:8080
  call "%BUNDLED_MVN%" spring-boot:run
) else (
  echo [FitChain] Bundled toolchain not found; using java and mvn from PATH.
  echo [FitChain] Make sure JDK 17+ is installed and JAVA_HOME points to it.
  echo [FitChain] Backend starting at http://localhost:8080
  call mvn spring-boot:run
)
