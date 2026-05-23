@echo off
cd /d "%~dp0"
.\mvnw.cmd -q exec:java -Dexec.mainClass="com.amazon.aws.tray_app.source.integration.ShortBigFileTest" -Dexec.classpathScope=test
