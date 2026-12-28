@echo off
rem Tries out all parts of PocketDroid on this computer; the result is in storage\check.txt
rem It takes the newest pocketdroid-v....exe in this folder
set "P=%~dp0pocketdroid.exe"
for /f "delims=" %%f in ('dir /b /o:d "%~dp0pocketdroid-v*.exe" 2^>nul') do set "P=%~dp0%%f"
start "" "%P%" --check %*
