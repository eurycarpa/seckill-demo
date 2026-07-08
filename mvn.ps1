# 本地 Maven 包装脚本（PATH 未刷新时可直接用）
$env:JAVA_HOME = "C:\tools\jdk-17"
$env:PATH = "C:\tools\apache-maven-3.9.6\bin;C:\tools\jdk-17\bin;" + $env:PATH
& "C:\tools\apache-maven-3.9.6\bin\mvn.cmd" @args
