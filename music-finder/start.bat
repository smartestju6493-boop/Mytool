@echo off
chcp 65001 >nul
setlocal EnableExtensions
title 비슷한 음악 찾기
cd /d "%~dp0"
set "SCRIPT=%~dp0music_finder.py"

rem 1) Python 런처 (python.org 설치)
where py >nul 2>nul
if not errorlevel 1 (
  py -3 -c "import sys; sys.exit(0 if sys.version_info >= (3,8) else 1)" >nul 2>nul
  if not errorlevel 1 (
    py -3 "%SCRIPT%" %*
    goto :done
  )
)

rem 2) PATH에 있는 python (Microsoft Store 가짜 python은 건너뜀)
python -c "import sys; sys.exit(0 if sys.version_info >= (3,8) else 1)" >nul 2>nul
if not errorlevel 1 (
  python "%SCRIPT%" %*
  goto :done
)

rem 3) Miniconda / Anaconda 등 자주 쓰는 설치 위치
for %%P in (
  "%USERPROFILE%\miniconda3\python.exe"
  "%USERPROFILE%\anaconda3\python.exe"
  "%USERPROFILE%\miniforge3\python.exe"
  "%USERPROFILE%\mambaforge\python.exe"
  "%LOCALAPPDATA%\miniconda3\python.exe"
  "%LOCALAPPDATA%\anaconda3\python.exe"
  "%ProgramData%\miniconda3\python.exe"
  "%ProgramData%\anaconda3\python.exe"
) do (
  if exist %%P (
    %%P "%SCRIPT%" %*
    goto :done
  )
)
for /d %%D in ("%LOCALAPPDATA%\Programs\Python\Python3*") do (
  if exist "%%D\python.exe" (
    "%%D\python.exe" "%SCRIPT%" %*
    goto :done
  )
)

echo.
echo   Python을 찾지 못했어요.
echo   아래 방법 중 하나로 설치한 뒤 이 파일을 다시 실행해 주세요.
echo.
echo     1) https://www.python.org/downloads/ 에서 내려받아 설치
echo        (설치 첫 화면에서 "Add python.exe to PATH" 체크)
echo     2) 명령 프롬프트에서:  winget install Python.Python.3.12
echo.
pause
exit /b 1

:done
rem 오류로 끝났으면 창이 바로 닫히지 않게 해서 내용을 읽을 수 있게 한다
if errorlevel 1 pause
endlocal
