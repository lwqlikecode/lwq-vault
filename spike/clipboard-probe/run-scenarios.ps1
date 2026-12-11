# M7 clipboard probe - ROUND 3 scenario replay (foreground injector). PROTOTYPE, throwaway.
#
# History that shapes this script:
#   Round 1 (evidence\, void): source's follow-up broadcasts were dropped by HyperOS
#     "Greezer" cached-broadcast handling.
#   Round 2 (evidence\run2\ + run2b\, both aborted at gate A6): fixing the broadcast
#     (--receiver-foreground) made source log SET_OK, but the collector then read a clip
#     whose label was NOT the fixture label (labelIsProbe=false) -- i.e. a broadcast-woken
#     cached process can call setPrimaryClip() "successfully" while the primary clipboard
#     does not change. Evidence: run2b\abort-collector.jsonl seq=8, abort-logcat.txt
#     "ClipboardService: Denying clipboard access ... not in focus".
#   Round 3 therefore injects the fixture from a genuinely foreground Activity
#     (com.lwq.baoku.clipboardsource/.SourceActivity, still write-only) and keeps every
#     gate: SET_OK must appear in source's own JSONL with via=activity*, and the first
#     foreground read must prove labelIsProbe=true AND the exact fixture token.
#
# Rules honoured here:
#   * every artefact goes to evidence\<run>\; the round-1 files in evidence\ are never
#     touched, and an existing run\scenarios.log is never overwritten (run3 -> run3b ...);
#   * logcat is only ever read with -d (no buffer clearing);
#   * a failed SET_OK gate is retried once, then the run stops, captures evidence and
#     tears down;
#   * the collector READ broadcast never carries receiver priority/foreground flags;
#   * non-fixture clipboard text is never logged: only NON_FIXTURE_REDACTED plus structural
#     fields (hasPrimaryClip / itemCount / mime / labelIsProbe).

$ErrorActionPreference = 'Continue'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$serial    = '9f0b9bce'
$root      = 'D:\codex\lwq-vault\spike\clipboard-probe'
$evRoot    = Join-Path $root 'evidence'
$COLLECTOR = 'com.lwq.baoku.clipboardprobe'
$SOURCE    = 'com.lwq.baoku.clipboardsource'
$READ_ACTION   = 'com.lwq.baoku.clipboardprobe.READ'
$WRITE_ACTIVITY = "$SOURCE/.SourceActivity"
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

# ---- evidence target: first free runN/runNb directory, never overwriting -------------
$runName = 'run3'
$ev = Join-Path $evRoot $runName
$n = 0
while (Test-Path (Join-Path $ev 'scenarios.log')) {
    $n++
    $suffix = ''
    for ($i = 0; $i -lt $n; $i++) { $suffix += 'b' }
    $runName = 'run3' + $suffix
    $ev = Join-Path $evRoot $runName
}
New-Item -ItemType Directory -Force -Path $ev | Out-Null
$log        = Join-Path $ev 'scenarios.log'
$cleanupLog = Join-Path $ev 'cleanup.log'
$script:cleanupMode = $false

function L([string]$text) {
    [System.IO.File]::AppendAllText($log, $text + "`n", $utf8NoBom)
    if ($script:cleanupMode) {
        [System.IO.File]::AppendAllText($cleanupLog, $text + "`n", $utf8NoBom)
    }
}

function Cmd([string]$tag, [string[]]$argv) {
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    L ('### ' + $tag + ' @ host=' + (Get-Date -Format 'HH:mm:ss.fff'))
    L ('CMD> adb -s ' + $serial + ' ' + ($argv -join ' '))
    $out  = & adb -s $serial @argv 2>&1
    $code = $LASTEXITCODE
    $sw.Stop()
    foreach ($line in @($out)) { L ('OUT| ' + [string]$line) }
    L ('RCS> exit=' + $code + ' durMs=' + $sw.ElapsedMilliseconds)
    return (@($out) -join "`n")
}

function Probe([string]$what) {
    $p = & adb -s $serial shell "pidof $COLLECTOR" 2>&1
    $t = ((@($p) -join ' ') -replace '\s+', ' ').Trim()
    L ('PID(' + $what + ')> ' + $t)
    return $t
}

function ProbeSource([string]$what) {
    $p = & adb -s $serial shell "pidof $SOURCE" 2>&1
    $t = ((@($p) -join ' ') -replace '\s+', ' ').Trim()
    L ('PID-SOURCE(' + $what + ')> ' + $t)
    return $t
}

function FrontCheck([string]$what) {
    $d = & adb -s $serial shell "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'" 2>&1
    $text = ((@($d) -join ' ') -replace '\s+', ' ').Trim()
    L ('FRONT(' + $what + ')> ' + $text)
    return $text
}

# Reads a private file through run-as; only well-formed JSONL lines are returned.
function Get-RemoteLines([string]$pkg, [string]$remote) {
    $o = & adb -s $serial shell "run-as $pkg cat $remote" 2>&1
    $lines = New-Object System.Collections.ArrayList
    foreach ($l in @($o)) {
        $s = [string]$l
        if ($s -like '{"*') { [void]$lines.Add($s.TrimEnd("`r")) }
    }
    return ,$lines
}

function Snap([string]$name, [string]$pkg, [string]$remote) {
    $content = & adb -s $serial shell "run-as $pkg cat $remote" 2>&1
    $arr  = @($content | ForEach-Object { [string]$_ })
    $dest = Join-Path $ev $name
    [System.IO.File]::WriteAllText($dest, ($arr -join "`n") + "`n", $utf8NoBom)
    L ('SNAP> ' + $name + ' lines=' + $arr.Count + ' bytes=' + (Get-Item $dest).Length)
    return ($arr -join "`n")
}

function LogcatSnap([string]$name, [string]$pattern) {
    $all = & adb -s $serial logcat -d -v threadtime -t 80000 2>&1
    $hit = @($all | Where-Object { ([string]$_).Trim().Length -gt 0 } |
             Select-String -Pattern $pattern | ForEach-Object { $_.Line })
    $dest = Join-Path $ev $name
    [System.IO.File]::WriteAllText($dest, ($hit -join "`n") + "`n", $utf8NoBom)
    L ('LOGCAT> ' + $name + ' hits=' + $hit.Count + ' pattern=' + $pattern + ' (logcat -d only)')
    return $hit
}

# ---- fixture injection gate -------------------------------------------------------

function Get-SourceSetOkLine([string]$token) {
    $needle = '"event":"SET_OK","token":"' + $token + '"'
    $found = $null
    foreach ($l in (Get-RemoteLines $SOURCE 'files/source.jsonl')) {
        if ($l.Contains($needle)) { $found = $l }
    }
    return $found
}

# Starts the write-only SourceActivity in the foreground; the activity writes on first
# window focus and finishes itself. Success = source's own JSONL has the exact SET_OK
# fragment for this token. am result=0 alone is never accepted. Two attempts, then stop.
function WriteFixture([string]$tag, [string]$token, [int]$timeoutMs = 14000) {
    $pre = @(Get-RemoteLines $SOURCE 'files/source.jsonl').Count
    $attempt = 0
    while ($attempt -lt 2) {
        $attempt++
        $t = $tag
        if ($attempt -gt 1) { $t = $tag + '-RETRY' }
        Cmd $t @('shell','am','start','-W','-n',$WRITE_ACTIVITY,'--es','token',$token) | Out-Null

        $sw = [System.Diagnostics.Stopwatch]::StartNew()
        $hit = $null
        while ($sw.ElapsedMilliseconds -lt $timeoutMs) {
            $hit = Get-SourceSetOkLine $token
            if ($null -ne $hit) { break }
            Start-Sleep -Milliseconds 300
        }
        $post = @(Get-RemoteLines $SOURCE 'files/source.jsonl').Count
        if ($null -ne $hit) {
            $via = 'unknown'
            if ($hit -match '"via":"([^"]+)"') { $via = $Matches[1] }
            L ('SETOK-GATE[' + $token + '] attempt=' + $attempt + ' ok=True via=' + $via +
               ' srcLinesBefore=' + $pre + ' srcLinesAfter=' + $post + ' waitMs=' + $sw.ElapsedMilliseconds)
            L ('SETOK-LINE[' + $token + '] ' + $hit)
            ProbeSource ('after-' + $token) | Out-Null
            Start-Sleep -Milliseconds 600   # let SourceActivity finish itself
            return $hit
        }
        L ('SETOK-GATE[' + $token + '] attempt=' + $attempt + ' MISSING (waitMs=' + $sw.ElapsedMilliseconds + ')')
        Start-Sleep -Milliseconds 800
    }
    throw ('SET_OK gate failed twice for token ' + $token)
}

# ---- collector assertions ---------------------------------------------------------

function Wait-CollectorMatch([string]$event, [string]$token, [string]$focus, [string]$resumed,
                             [int]$timeoutMs = 12000, [int]$intervalMs = 300, [string]$probe = '') {
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    while ($sw.ElapsedMilliseconds -lt $timeoutMs) {
        $hit = $null
        foreach ($l in (Get-RemoteLines $COLLECTOR 'files/probe.jsonl')) {
            if (-not $l.Contains('"event":"' + $event + '"')) { continue }
            if ($token   -ne '' -and -not $l.Contains('"token":"' + $token + '"')) { continue }
            if ($focus   -ne '' -and -not $l.Contains('"hasFocus":' + $focus)) { continue }
            if ($resumed -ne '' -and -not $l.Contains('"resumed":' + $resumed)) { continue }
            if ($probe   -ne '' -and -not $l.Contains('"labelIsProbe":' + $probe)) { continue }
            $hit = $l
        }
        if ($null -ne $hit) { return $hit }
        Start-Sleep -Milliseconds $intervalMs
    }
    return $null
}

function Get-LatestCollectorEvent([string]$event) {
    $last = $null
    foreach ($l in (Get-RemoteLines $COLLECTOR 'files/probe.jsonl')) {
        if ($l.Contains('"event":"' + $event + '"')) { $last = $l }
    }
    return $last
}

function Assert-Collector([string]$label, [string]$event, [string]$token, [string]$focus,
                          [string]$resumed, [int]$timeoutMs = 12000, [string]$probe = '') {
    $hit = Wait-CollectorMatch $event $token $focus $resumed $timeoutMs 300 $probe
    if ($null -eq $hit) {
        L ('ASSERT-FAIL[' + $label + '] event=' + $event + ' token=' + $token +
           ' hasFocus=' + $focus + ' resumed=' + $resumed + ' labelIsProbe=' + $probe)
        throw ('collector assertion failed: ' + $label)
    }
    L ('ASSERT-OK[' + $label + '] ' + $hit)
    return $hit
}

# Listener evidence: the token must have produced a LISTENER_CLIP_CHANGED read. The
# resumed/hasFocus values at that moment are recorded as-is (a foreground injector
# necessarily makes the collector lose focus), so they are never asserted here.
function Assert-Listener([string]$label, [string]$token, [int]$timeoutMs = 10000) {
    $hit = Wait-CollectorMatch 'LISTENER_CLIP_CHANGED' $token '' '' $timeoutMs
    if ($null -eq $hit) {
        L ('ASSERT-FAIL[' + $label + '] no LISTENER_CLIP_CHANGED line for token ' + $token)
        return $null
    }
    L ('ASSERT-OK[' + $label + '] ' + $hit)
    return $hit
}

function Cleanup([string]$reason) {
    $script:cleanupMode = $true
    L ''
    L ('CLEANUP-BEGIN reason=' + $reason + ' @ ' + (Get-Date -Format 'o'))
    # Undo the A0 appops experiment before teardown. Wrapped so a failure here never blocks
    # the force-stop/uninstall sequence below.
    try {
        Cmd 'APPOPS-restore-foreground' @('shell','cmd','appops','set',$COLLECTOR,'READ_CLIPBOARD','foreground') | Out-Null
        Cmd 'APPOPS-restore-foreground-uid' @('shell','cmd','appops','set','--uid',$COLLECTOR,'READ_CLIPBOARD','foreground') | Out-Null
    } catch {
        L ('APPOPS-RESTORE-ERROR> ' + $_.Exception.Message)
    }
    Cmd 'G1-force-stop-collector' @('shell','am','force-stop',$COLLECTOR) | Out-Null
    Cmd 'G2-force-stop-source'    @('shell','am','force-stop',$SOURCE)    | Out-Null
    Start-Sleep -Milliseconds 900
    Cmd 'G3-uninstall-collector'  @('uninstall',$COLLECTOR) | Out-Null
    Cmd 'G4-uninstall-source'     @('uninstall',$SOURCE)    | Out-Null
    Start-Sleep -Milliseconds 900
    Cmd 'G5-pm-list-residual' @('shell',"pm list packages | grep -E 'clipboardprobe|clipboardsource' ; echo PM_LIST_DONE") | Out-Null
    Cmd 'G6-dumpsys-package-collector' @('shell',"dumpsys package com.lwq.baoku.clipboardprobe | head -5 ; echo DUMPSYS_DONE") | Out-Null
    Cmd 'G7-dumpsys-package-source'    @('shell',"dumpsys package com.lwq.baoku.clipboardsource | head -5 ; echo DUMPSYS_DONE") | Out-Null
    Cmd 'G8-pidof-collector' @('shell','pidof com.lwq.baoku.clipboardprobe ; echo PIDOF_DONE') | Out-Null
    Cmd 'G9-pidof-source'    @('shell','pidof com.lwq.baoku.clipboardsource ; echo PIDOF_DONE') | Out-Null
    Cmd 'G10-pm-list-all-clipboard' @('shell',"pm list packages | grep -i clipboard ; echo PM_LIST_DONE") | Out-Null
    L ('CLEANUP-END @ ' + (Get-Date -Format 'o'))
    $script:cleanupMode = $false
}

# ------------------------------------------------------------------------ preflight
L ('RUN-START host=' + (Get-Date -Format 'o') + ' serial=' + $serial + ' run=' + $runName)
L ('replay-script=' + $PSCommandPath)
L 'injector=com.lwq.baoku.clipboardsource/.SourceActivity (foreground write-only)'
L 'round1-evidence-pinned=62D57C02F0D2C5C07CCDAADB3036EC15003C1529F21E0AEA586FA318259548B2'

$abortReason = $null
try {
    Cmd 'P0-adb-devices' @('devices') | Out-Null
    Cmd 'P1-pm-list-packages' @('shell',"pm list packages | grep -E 'clipboardprobe|clipboardsource'") | Out-Null
    Cmd 'P2-dumpsys-collector-provenance' @('shell',"dumpsys package com.lwq.baoku.clipboardprobe | grep -E 'versionName|firstInstallTime|lastUpdateTime'") | Out-Null
    Cmd 'P3-dumpsys-source-provenance'    @('shell',"dumpsys package com.lwq.baoku.clipboardsource | grep -E 'versionName|firstInstallTime|lastUpdateTime'") | Out-Null
    Cmd 'P4-force-stop-both-before-run' @('shell',"am force-stop $COLLECTOR ; am force-stop $SOURCE ; echo PRESTOP_DONE") | Out-Null
    Start-Sleep -Milliseconds 900
    Probe 'P5-collector-stopped' | Out-Null
    ProbeSource 'P5-source-stopped' | Out-Null
    $screen = & adb -s $serial shell "dumpsys power | grep mWakefulness= ; dumpsys window | grep mDreamingLockscreen" 2>&1
    foreach ($x in @($screen)) { L ('SCREEN> ' + [string]$x) }
    $srcBase = @(Get-RemoteLines $SOURCE 'files/source.jsonl').Count
    $colBase = @(Get-RemoteLines $COLLECTOR 'files/probe.jsonl').Count
    L ('BASELINE source.jsonl lines=' + $srcBase + ' collector probe.jsonl lines=' + $colBase)

    # ---------------------------------------------- A0: READ_CLIPBOARD appops experiment
    # Hypothesis: the "not in focus" denial is an appops verdict (OP_READ_CLIPBOARD has
    # default mode MODE_FOREGROUND), not a hard-coded focus lock. Setting it to allow is the
    # only user-side lever that could make background clipboard sync possible.
    # A0 runs here, after P4 force-stopped both packages, so the package-level mode is already
    # in force before the collector process starts and caches its AppOpsManager verdicts.
    # Cleanup restores 'foreground'; uninstall removes the package-level override with the pkg.
    Cmd 'A0a-appops-get-before' @('shell','cmd','appops','get',$COLLECTOR,'READ_CLIPBOARD') | Out-Null
    Cmd 'A0b-appops-set-allow' @('shell','cmd','appops','set',$COLLECTOR,'READ_CLIPBOARD','allow') | Out-Null
    Cmd 'A0b2-appops-set-allow-uid' @('shell','cmd','appops','set','--uid',$COLLECTOR,'READ_CLIPBOARD','allow') | Out-Null
    Cmd 'A0c-appops-get-after' @('shell','cmd','appops','get',$COLLECTOR,'READ_CLIPBOARD') | Out-Null
    Cmd 'A0c2-appops-get-after-uid' @('shell','cmd','appops','get','--uid',$COLLECTOR,'READ_CLIPBOARD') | Out-Null

    # ------------------------------------------------ A: fixture, launch, focus gate
    WriteFixture 'A1-write-M7PROBE_INIT' 'M7PROBE_INIT' | Out-Null
    Probe 'A2-before-collector-launch' | Out-Null
    Snap 'stepA0-source.jsonl' $SOURCE 'files/source.jsonl' | Out-Null

    Cmd 'A3-start-collector' @('shell','am','start','-W','-n',"$COLLECTOR/.MainActivity") | Out-Null
    Start-Sleep -Milliseconds 2000
    $aFront = FrontCheck 'A4-after-launch'
    if ($aFront -notmatch 'clipboardprobe') { throw ('collector not topResumedActivity after launch: ' + $aFront) }
    Probe 'A5-foreground' | Out-Null
    # Gate: the focused read must show the fixture's own label AND the exact token, which
    # is what proves the injector write really landed on the primary clipboard.
    Assert-Collector 'A6-focus-gained-init' 'ON_WINDOW_FOCUS_GAINED_READ' 'M7PROBE_INIT' 'true' 'true' 15000 'true' | Out-Null
    $aResume = Get-LatestCollectorEvent 'ON_RESUME_READ'
    if ($aResume) { L ('A7-resume-read ' + $aResume) } else { L 'A7-resume-read MISSING' }
    Snap 'stepA-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null
    LogcatSnap 'stepA-logcat.txt' 'M7PROBE|ClipboardService|SecurityException' | Out-Null

    # --------------------------- B: foreground inject, twice, with listener capture
    WriteFixture 'B1-write-M7PROBE_FG_1' 'M7PROBE_FG_1' | Out-Null
    Cmd 'B2-return-collector' @('shell','am','start','-W','-n',"$COLLECTOR/.MainActivity") | Out-Null
    Start-Sleep -Milliseconds 1500
    FrontCheck 'B3-front' | Out-Null
    Assert-Listener 'B4-listener-fg1' 'M7PROBE_FG_1' | Out-Null

    WriteFixture 'B5-write-M7PROBE_FG_2' 'M7PROBE_FG_2' | Out-Null
    Cmd 'B6-return-collector' @('shell','am','start','-W','-n',"$COLLECTOR/.MainActivity") | Out-Null
    Start-Sleep -Milliseconds 1500
    FrontCheck 'B7-front' | Out-Null
    Assert-Listener 'B8-listener-fg2' 'M7PROBE_FG_2' | Out-Null
    Probe 'B9-foreground' | Out-Null
    Snap 'stepB-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null
    Snap 'stepB-source.jsonl' $SOURCE 'files/source.jsonl' | Out-Null
    LogcatSnap 'stepB-logcat.txt' 'M7PROBE' | Out-Null

    # ------------------------------------- C: HOME -> background, three spaced writes
    FrontCheck 'C1-before-home' | Out-Null
    Cmd 'C2-keyevent-HOME' @('shell','input','keyevent','KEYCODE_HOME') | Out-Null
    Start-Sleep -Milliseconds 2000
    $cFront = FrontCheck 'C3-after-home'
    if ($cFront -match 'clipboardprobe') { throw ('collector still foreground after HOME: ' + $cFront) }
    $cPid = Probe 'C4-background-pid'
    if ($cPid -eq '') { throw 'collector process died after HOME' }
    $cBack = Wait-CollectorMatch 'WINDOW_FOCUS_CHANGED' '' 'false' 'false' 12000
    if ($null -eq $cBack) { throw 'no WINDOW_FOCUS_CHANGED hasFocus=false after HOME' }
    L ('BG-STATE[C5] ' + $cBack)
    Snap 'stepC0-background-state-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null

    WriteFixture 'C6-write-M7PROBE_BG_1' 'M7PROBE_BG_1' | Out-Null
    WriteFixture 'C7-write-M7PROBE_BG_2' 'M7PROBE_BG_2' | Out-Null
    WriteFixture 'C8-write-M7PROBE_BG_3' 'M7PROBE_BG_3' | Out-Null
    Start-Sleep -Milliseconds 2000
    Probe 'C9-background-after-writes' | Out-Null
    $cAfter = FrontCheck 'C10-after-writes-no-return'
    if ($cAfter -match 'clipboardprobe') { L 'WARN[C10] collector became foreground during background writes' }
    Snap 'stepC-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null
    Snap 'stepC-source.jsonl' $SOURCE 'files/source.jsonl' | Out-Null
    LogcatSnap 'stepC-logcat.txt' 'M7PROBE|ClipboardService' | Out-Null

    # Observation, not a gate: report per-token whether the background listener fired.
    foreach ($t in @('M7PROBE_BG_1','M7PROBE_BG_2','M7PROBE_BG_3')) {
        $m = Wait-CollectorMatch 'LISTENER_CLIP_CHANGED' $t '' '' 1500
        if ($null -eq $m) { L ('BG-LISTENER[' + $t + '] not-observed') }
        else { L ('BG-LISTENER[' + $t + '] observed: ' + $m) }
    }

    # Run-time re-check: the package-level allow set in A0 must still be in force here, after
    # three background writes; otherwise a C-section "not-observed" would be unattributable.
    Cmd 'C-appops-still-allow' @('shell','cmd','appops','get',$COLLECTOR,'READ_CLIPBOARD') | Out-Null
    Cmd 'C-appops-still-allow-uid' @('shell','cmd','appops','get','--uid',$COLLECTOR,'READ_CLIPBOARD') | Out-Null

    # ---------------------------- D: background read through the exported broadcast
    # No receiver priority/foreground flags: ordinary background path.
    # Non-blocking observation: on this HyperOS build the broadcast to a cached process can be
    # dropped by "Greezer" (see run3\abort-logcat.txt:477 "need cached broadcast"). A missing
    # delivery proves the CONTROL CHANNEL was not delivered; it does NOT prove what
    # ClipboardService would answer to a background read, so the read stays UNMEASURED.
    Cmd 'D1-background-broadcast-read' @('shell','am','broadcast','-n',"$COLLECTOR/.ProbeReadReceiver",'-a',$READ_ACTION,'--es','note','M7PROBE_BG_PROBE') | Out-Null
    $recv = Wait-CollectorMatch 'BROADCAST_RECEIVED' '' '' '' 12000
    if ($null -eq $recv) {
        L 'D-READ-NOT-DELIVERED[D2] no BROADCAST_RECEIVED within 12000ms; receiver never ran, background direct read NOT EXECUTED and remains UNMEASURED'
        L 'D-READ-NOT-DELIVERED-NOTE[D2] ordinary broadcast only: no --receiver-foreground, no --receiver-include-background, no priority flag'
    } else {
        L ('BROADCAST-RECEIVED[D2] ' + $recv)
        $hit = Wait-CollectorMatch 'BROADCAST_READ' '' '' '' 12000
        if ($null -eq $hit) { L 'D-READ-NOT-DELIVERED[D3] receiver ran but logged no BROADCAST_READ line' }
        else { L ('BROADCAST-READ[D3] ' + $hit) }
    }
    Start-Sleep -Milliseconds 1200
    $dFront = FrontCheck 'D4-after-broadcast-no-activity-expected'
    if ($dFront -match 'clipboardprobe') { L 'WARN[D4] collector became foreground after READ broadcast' }
    Probe 'D5-after-broadcast' | Out-Null
    Snap 'stepD-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null
    LogcatSnap 'stepD-logcat.txt' 'M7PROBE|BROADCAST_READ_RESULT|ClipboardService|SecurityException|Greezer|Denial' | Out-Null

    # --------------------------------------- E: return to foreground, then a control
    Cmd 'E1-return-foreground' @('shell','am','start','-W','-n',"$COLLECTOR/.MainActivity") | Out-Null
    Start-Sleep -Milliseconds 2500
    FrontCheck 'E2-after-return' | Out-Null
    Probe 'E3-foreground' | Out-Null
    $resumeRead = Get-LatestCollectorEvent 'ON_RESUME_READ'
    if ($resumeRead) { L ('FG-RETURN-RESUME[E4] ' + $resumeRead) } else { L 'FG-RETURN-RESUME[E4] MISSING' }
    $focusRead = Get-LatestCollectorEvent 'ON_WINDOW_FOCUS_GAINED_READ'
    if ($focusRead) { L ('FG-RETURN-FOCUS[E5] ' + $focusRead) } else { L 'FG-RETURN-FOCUS[E5] MISSING' }
    Snap 'stepE-resume-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null

    WriteFixture 'E6-write-M7PROBE_FG_3' 'M7PROBE_FG_3' | Out-Null
    Cmd 'E7-return-collector' @('shell','am','start','-W','-n',"$COLLECTOR/.MainActivity") | Out-Null
    Start-Sleep -Milliseconds 1500
    FrontCheck 'E8-front' | Out-Null
    Assert-Listener 'E9-listener-fg3' 'M7PROBE_FG_3' | Out-Null
    Snap 'stepE-fg3-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null
    LogcatSnap 'stepE-logcat.txt' 'M7PROBE|ClipboardService|SecurityException' | Out-Null

    # ------------------------------------------------------- F: final capture
    Snap 'final-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null
    Snap 'final-source.jsonl' $SOURCE 'files/source.jsonl' | Out-Null
    LogcatSnap 'final-logcat.txt' 'M7PROBE|M7PROBE_SOURCE|ClipboardService|SecurityException|Greezer|Denial' | Out-Null
    Probe 'F-before-teardown' | Out-Null

    # ------------------------------------------------------------ G: done marker
    try {
        WriteFixture 'G1-write-M7PROBE_DONE' 'M7PROBE_DONE' | Out-Null
        L 'DONE-MARKER[G1] SET_OK'
    } catch {
        L ('DONE-MARKER[G1] SKIPPED-SET_OK-UNPROVEN: ' + $_.Exception.Message)
    }
    Snap 'final-source-with-done.jsonl' $SOURCE 'files/source.jsonl' | Out-Null
}
catch {
    $abortReason = $_.Exception.Message
    L ('ABORT> ' + $abortReason)
    L ('ABORT-STACK> ' + $_.ScriptStackTrace)
    try {
        Snap 'abort-collector.jsonl' $COLLECTOR 'files/probe.jsonl' | Out-Null
        Snap 'abort-source.jsonl' $SOURCE 'files/source.jsonl' | Out-Null
        LogcatSnap 'abort-logcat.txt' 'M7PROBE|M7PROBE_SOURCE|ClipboardService|SecurityException|Greezer|Denial' | Out-Null
        Probe 'abort-pidof' | Out-Null
        FrontCheck 'abort-front' | Out-Null
    } catch {
        L ('ABORT-CAPTURE-ERROR> ' + $_.Exception.Message)
    }
}
finally {
    Cleanup $(if ($abortReason) { 'gate-failure: ' + $abortReason } else { 'normal-completion' })
}

if ($abortReason) {
    L ('RUN-ABORTED ' + $abortReason)
    Write-Output ('scenario log: ' + $log)
    Write-Output ('ABORTED: ' + $abortReason)
    exit 2
}
L ('RUN-END host=' + (Get-Date -Format 'o'))
Write-Output ('scenario log: ' + $log)
Write-Output ('cleanup log: ' + $cleanupLog)
Write-Output 'RUN-OK'
