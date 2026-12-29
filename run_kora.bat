@echo off
cd /d "C:\Users\Imran\Kora"
call gradlew.bat :app:assembleDebug
if errorlevel 1 exit /b 1
adb install -r "app\build\outputs\apk\debug\app-debug.apk"
if errorlevel 1 exit /b 1
adb shell monkey -p com.example.kora -c android.intent.category.LAUNCHER 1
