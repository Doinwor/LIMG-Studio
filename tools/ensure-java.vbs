Option Explicit
' Авто-загрузка 32-битного JRE 8, если в системе нет Java (Windows 7 - Windows 11)
Dim fso, sh, here, appDir, runtimeDir, destDir, zipPath, javaw, ps1, url, sha
Set fso = CreateObject("Scripting.FileSystemObject")
Set sh = CreateObject("WScript.Shell")
here = fso.GetParentFolderName(WScript.ScriptFullName)
appDir = fso.GetParentFolderName(here)
runtimeDir = fso.BuildPath(appDir, "runtime")
destDir = fso.BuildPath(runtimeDir, "jre8")
zipPath = fso.BuildPath(runtimeDir, "jre8-download.zip")
ps1 = fso.BuildPath(here, "download-jre.ps1")
url = "https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u472-b08/OpenJDK8U-jre_x86-32_windows_hotspot_8u472b08.zip"
sha = "21a2c5af684a658f1484daa85eabf4961ab9de28c0efbf31da2381d77fce3b5f"

If Not fso.FolderExists(runtimeDir) Then fso.CreateFolder runtimeDir

javaw = fso.BuildPath(fso.BuildPath(destDir, "bin"), "javaw.exe")
If IsCompleteJre(destDir) Then
  WritePath javaw
  WScript.Echo "Java already present: " & javaw
  WScript.Quit 0
End If
If fso.FolderExists(destDir) Then
  WScript.Echo "Existing Java runtime is incomplete/damaged - removing it..."
  On Error Resume Next : fso.DeleteFolder destDir, True : On Error GoTo 0
End If

If Not fso.FileExists(zipPath) Then
  ' Офлайн-вариант: пользователь положил скачанный архив рядом с программой
  Dim localZip
  For Each localZip In Array(fso.BuildPath(appDir, "jre8.zip"), fso.BuildPath(here, "jre8.zip"))
    If fso.FileExists(localZip) Then
      If CheckSha(localZip, sha) Then
        WScript.Echo "Using local verified archive: " & localZip
        fso.CopyFile localZip, zipPath, True
        Exit For
      End If
    End If
  Next
End If

If Not fso.FileExists(zipPath) Then
  WScript.Echo "Java not found. Downloading 32-bit Java 8 (Temurin JRE 8u472, x86)..."
  WScript.Echo "URL: " & url
  WScript.Echo "Target: " & zipPath
  WScript.Echo ""
  If Not DownloadZip(url, zipPath, ps1, sha) Then
    WScript.Echo ""
    WScript.Echo "ERROR: Automatic Java download failed."
    WScript.Echo "Manual option (32-bit / x86 Java 8 for Windows 7-11):"
    WScript.Echo "  " & url
    WScript.Echo "Save it as:"
    WScript.Echo "  " & zipPath
    WScript.Echo "Then run run.cmd again."
    WScript.Echo "Alternative (if CPU is very old): Azul Zulu JRE 8 x86 (32-bit) ZIP from:"
    WScript.Echo "  https://www.azul.com/downloads/?version=java-8-lts&os=windows&architecture=x86-32-bit&package=jre"
    WScript.Quit 1
  End If
End If

WScript.Echo "Checking archive..."
If Not CheckSha(zipPath, sha) Then
  WScript.Echo "ERROR: SHA-256 mismatch for " & zipPath
  On Error Resume Next
  fso.DeleteFile zipPath, True
  On Error GoTo 0
  WScript.Quit 1
End If

WScript.Echo "Extracting Java 8..."
If Not ExtractZip(zipPath, destDir) Then
  WScript.Echo "ERROR: Failed to extract Java archive: " & zipPath
  WScript.Quit 1
End If

javaw = fso.BuildPath(fso.BuildPath(destDir, "bin"), "javaw.exe")
If Not IsCompleteJre(destDir) Then
  WScript.Echo "ERROR: extracted Java runtime is incomplete (jvm.cfg / jvm.dll missing)."
  WScript.Quit 1
End If

On Error Resume Next
fso.DeleteFile zipPath, True
On Error GoTo 0

WritePath javaw
WScript.Echo "Java 8 ready: " & javaw
WScript.Quit 0

Function IsCompleteJre(d)
  Dim b, l
  IsCompleteJre = False
  If Not fso.FolderExists(d) Then Exit Function
  b = fso.BuildPath(d, "bin")
  l = fso.BuildPath(d, "lib")
  If Not fso.FileExists(fso.BuildPath(b, "javaw.exe")) Then Exit Function
  If Not fso.FileExists(fso.BuildPath(b, "java.exe")) Then Exit Function
  If Not fso.FileExists(fso.BuildPath(b, "jli.dll")) Then Exit Function
  If Not (fso.FileExists(fso.BuildPath(l, "jvm.cfg")) Or fso.FileExists(fso.BuildPath(l, "i386\jvm.cfg")) Or fso.FileExists(fso.BuildPath(l, "amd64\jvm.cfg"))) Then Exit Function
  If Not fso.FileExists(fso.BuildPath(l, "rt.jar")) Then Exit Function
  If Not (fso.FileExists(fso.BuildPath(b, "client\jvm.dll")) Or fso.FileExists(fso.BuildPath(b, "server\jvm.dll"))) Then Exit Function
  IsCompleteJre = True
End Function

Sub WritePath(p)
  Dim st
  Set st = CreateObject("ADODB.Stream")
  st.Type = 2 : st.Charset = "utf-8" : st.Open
  st.WriteText p
  st.SaveToFile fso.BuildPath(runtimeDir, "javaw.path"), 2
  st.Close
End Sub

Function DownloadZip(u, outFile, scriptPath, expectedSha)
  Dim cmd, rc, tmp
  DownloadZip = False

  If fso.FileExists(outFile) Then
    If CheckSha(outFile, expectedSha) Then
      WScript.Echo "Using existing downloaded archive (SHA-256 OK)."
      DownloadZip = True
      Exit Function
    End If
    WScript.Echo "Existing archive has wrong checksum, re-downloading..."
    On Error Resume Next : fso.DeleteFile outFile, True : On Error GoTo 0
  End If

  WScript.Echo "Trying certutil download (shows progress)..."
  On Error Resume Next
  cmd = "certutil -urlcache -split -f """ & u & """ """ & outFile & """"
  rc = sh.Run(cmd, 1, True)
  On Error GoTo 0
  If fso.FileExists(outFile) Then
    If CheckSha(outFile, expectedSha) Then
      WScript.Echo "Download complete (certutil)."
      DownloadZip = True
      Exit Function
    End If
    WScript.Echo "certutil downloaded file but SHA-256 mismatch."
    On Error Resume Next : fso.DeleteFile outFile, True : On Error GoTo 0
  Else
    WScript.Echo "certutil download failed."
  End If

  WScript.Echo "Trying bitsadmin download (shows progress)..."
  On Error Resume Next
  cmd = "bitsadmin /transfer LIMGJava8 /download /priority foreground """ & u & """ """ & outFile & """"
  rc = sh.Run(cmd, 1, True)
  On Error GoTo 0
  If fso.FileExists(outFile) Then
    If CheckSha(outFile, expectedSha) Then
      WScript.Echo "Download complete (bitsadmin)."
      DownloadZip = True
      Exit Function
    End If
    WScript.Echo "bitsadmin downloaded file but SHA-256 mismatch."
    On Error Resume Next : fso.DeleteFile outFile, True : On Error GoTo 0
  Else
    WScript.Echo "bitsadmin download failed."
  End If

  If fso.FileExists(scriptPath) Then
    WScript.Echo "Trying PowerShell download..."
    cmd = "powershell.exe -NoProfile -ExecutionPolicy Bypass -File """ & scriptPath & """ -Url """ & u & """ -OutFile """ & outFile & """ -Sha256 """ & expectedSha & """"
    rc = sh.Run(cmd, 1, True)
    If fso.FileExists(outFile) Then
      If CheckSha(outFile, expectedSha) Then
        WScript.Echo "Download complete (PowerShell)."
        DownloadZip = True
        Exit Function
      End If
      On Error Resume Next : fso.DeleteFile outFile, True : On Error GoTo 0
    End If
    WScript.Echo "PowerShell download failed (code " & rc & ")."
  End If

  WScript.Echo "Trying WinHTTP download (may take a few minutes, no progress bar)..."
  If DownloadWinHttp(u, outFile) Then
    If CheckSha(outFile, expectedSha) Then
      WScript.Echo "Download complete (WinHTTP)."
      DownloadZip = True
      Exit Function
    End If
    WScript.Echo "WinHTTP downloaded file but SHA-256 mismatch."
    On Error Resume Next : fso.DeleteFile outFile, True : On Error GoTo 0
  Else
    WScript.Echo "WinHTTP download failed."
  End If

  DownloadZip = False
End Function

Function DownloadWinHttp(u, outFile)
  On Error Resume Next
  Dim req, stm
  DownloadWinHttp = False
  Set req = CreateObject("WinHttp.WinHttpRequest.5.1")
  If Err.Number <> 0 Then Err.Clear : Exit Function
  req.SetTimeouts 30000, 30000, 120000, 600000
  req.Open "GET", u, False
  req.SetRequestHeader "User-Agent", "LIMGStudio/3.0"
  req.Send
  If Err.Number <> 0 Then
    WScript.Echo "WinHTTP error: " & Err.Description
    Err.Clear
    Exit Function
  End If
  If req.Status <> 200 Then
    WScript.Echo "WinHTTP HTTP status: " & req.Status
    Exit Function
  End If
  Set stm = CreateObject("ADODB.Stream")
  stm.Type = 1 : stm.Open
  stm.Write req.ResponseBody
  stm.SaveToFile outFile, 2
  stm.Close
  DownloadWinHttp = fso.FileExists(outFile)
  On Error GoTo 0
End Function

Function CheckSha(outFile, expectedSha)
  On Error Resume Next
  Dim e, line, cleaned
  CheckSha = False
  If Not fso.FileExists(outFile) Then Exit Function
  Set e = sh.Exec("certutil -hashfile """ & outFile & """ SHA256")
  Do While Not e.StdOut.AtEndOfStream
    line = Trim(e.StdOut.ReadLine())
    cleaned = LCase(Replace(Replace(Replace(line, " ", ""), ":", ""), vbTab, ""))
    If Len(cleaned) = 64 Then
      If cleaned = LCase(expectedSha) Then CheckSha = True
      Exit Do
    End If
  Loop
  On Error GoTo 0
End Function

Function ExtractZip(zipPath, destDir)
  Dim cmd, rc, shApp, zipObj, destObj, i, sf, foundNested
  ExtractZip = False

  ' Чистим неполную/повреждённую распаковку
  On Error Resume Next
  If fso.FolderExists(destDir) Then
    If Not IsCompleteJre(destDir) Then fso.DeleteFolder destDir, True
  End If
  On Error GoTo 0
  If Not fso.FolderExists(destDir) Then fso.CreateFolder destDir

  ' 1) .NET ZipFile через PowerShell (есть если установлен .NET 4.5+)
  WScript.Echo "Trying .NET extraction..."
  On Error Resume Next
  cmd = "powershell.exe -NoProfile -ExecutionPolicy Bypass -Command ""$ErrorActionPreference='Stop'; Add-Type -AssemblyName System.IO.Compression.FileSystem; [System.IO.Compression.ZipFile]::ExtractToDirectory('" & Replace(zipPath,"'","''") & "','" & Replace(destDir,"'","''") & "')"""
  rc = sh.Run(cmd, 0, True)
  On Error GoTo 0
  If FlattenJre(destDir) Then
    WScript.Echo "Extraction complete (.NET)."
    ExtractZip = True
    Exit Function
  End If

  ' 2) Expand-Archive (PowerShell 5+)
  WScript.Echo "Trying PowerShell Expand-Archive..."
  On Error Resume Next
  cmd = "powershell.exe -NoProfile -ExecutionPolicy Bypass -Command ""$ErrorActionPreference='Stop'; Expand-Archive -LiteralPath '" & Replace(zipPath, "'", "''") & "' -DestinationPath '" & Replace(destDir, "'", "''") & "' -Force"""
  rc = sh.Run(cmd, 0, True)
  On Error GoTo 0
  If FlattenJre(destDir) Then
    WScript.Echo "Extraction complete (PowerShell)."
    ExtractZip = True
    Exit Function
  End If

  ' 3) Встроенный Windows Shell (Win7+), асинхронный - ждём, НЕ трогаем файлы во время копирования
  WScript.Echo "Trying Windows shell extraction (this can take 1-2 minutes)..."
  On Error Resume Next
  ' Чистим перед shell-распаковкой
  If fso.FolderExists(destDir) Then
    If Not IsCompleteJre(destDir) Then fso.DeleteFolder destDir, True
  End If
  If Not fso.FolderExists(destDir) Then fso.CreateFolder destDir
  Set shApp = CreateObject("Shell.Application")
  If Err.Number <> 0 Then
    WScript.Echo "Shell.Application unavailable: " & Err.Description
    Err.Clear
    On Error GoTo 0
    Exit Function
  End If
  Set zipObj = shApp.NameSpace(CStr(zipPath))
  Set destObj = shApp.NameSpace(CStr(destDir))
  If Err.Number <> 0 Or zipObj Is Nothing Or destObj Is Nothing Then
    WScript.Echo "Cannot open zip/folder for shell extraction."
    Err.Clear
    On Error GoTo 0
    Exit Function
  End If
  destObj.CopyHere zipObj.Items(), 20
  ' Ждём ПОЛНОЙ распаковки (все ключевые файлы + стабильный размер rt.jar), не трогаем файлы во время копирования
  For i = 0 To 300
    WScript.Sleep 1000
    If (i Mod 10) = 0 Then WScript.Echo "  extracting... " & i & "s"
    If IsCompleteJre(destDir) And IsStableFile(fso.BuildPath(destDir, "lib\rt.jar")) Then Exit For
    ' Adoptium zip распаковывается как вложенная папка jdk8u...-jre
    If fso.FolderExists(destDir) Then
      foundNested = False
      For Each sf In fso.GetFolder(destDir).SubFolders
        If IsCompleteJre(sf.Path) Then
          foundNested = True
          Exit For
        End If
      Next
      If foundNested Then Exit For
    End If
  Next
  On Error GoTo 0

  If FlattenJre(destDir) Then
    WScript.Echo "Extraction complete (Windows shell)."
    ExtractZip = True
    Exit Function
  End If

  WScript.Echo "ERROR: extraction did not produce a complete Java runtime"
  ExtractZip = False
End Function

Function IsStableFile(p)
  Dim s1, s2
  IsStableFile = False
  On Error Resume Next
  If Not fso.FileExists(p) Then Exit Function
  s1 = fso.GetFile(p).Size
  WScript.Sleep 1200
  s2 = fso.GetFile(p).Size
  On Error GoTo 0
  If s1 > 1000000 And s1 = s2 Then IsStableFile = True
End Function

Function FlattenJre(destDir)
  Dim subf, f
  FlattenJre = False
  If IsCompleteJre(destDir) Then
    FlattenJre = True
    Exit Function
  End If
  For Each subf In fso.GetFolder(destDir).SubFolders
    If IsCompleteJre(subf.Path) Then
      For Each f In subf.SubFolders
        fso.MoveFolder f.Path, fso.BuildPath(destDir, f.Name)
      Next
      For Each f In subf.Files
        fso.MoveFile f.Path, fso.BuildPath(destDir, f.Name)
      Next
      On Error Resume Next
      fso.DeleteFolder subf.Path, True
      On Error GoTo 0
      FlattenJre = IsCompleteJre(destDir)
      Exit Function
    End If
  Next
End Function
