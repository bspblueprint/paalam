# The FTP server and its network library are found by name at run time.
-keep class org.apache.ftpserver.** { *; }
-keep class org.apache.mina.** { *; }
-dontwarn org.apache.ftpserver.**
-dontwarn org.apache.mina.**
-dontwarn org.slf4j.**
-dontwarn javax.**
-dontwarn org.springframework.**
-keep class org.apache.commons.net.ftp.** { *; }
