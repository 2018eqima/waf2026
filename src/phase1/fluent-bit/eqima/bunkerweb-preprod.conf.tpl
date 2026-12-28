# EQIMA AI Shield - Phase 1
# BunkerWeb preprod log collection template.
# __BUNKERWEB_PREPROD_LOG__ is replaced by eqima-resolve-cid.sh with the actual CID path.

# ─── INPUT ───────────────────────────────────────────────────────────────────
[INPUT]
    Name              tail
    Tag               bw.preprod.raw
    Path              __BUNKERWEB_PREPROD_LOG__
    # Exclude preprod1 CID (defense in depth - CID is static and known)
    Exclude_Path      /var/lib/docker/containers/fa4817f146df*/*-json.log
    Parser            docker_json
    DB                /var/lib/fluent-bit/offsets-bunkerweb-preprod.db
    DB.Sync           Normal
    Refresh_Interval  5
    Read_from_Head    False
    # Buffer limits
    Buffer_Chunk_Size 32k
    Buffer_Max_Size   128k
    # Skip lines that cannot be parsed as Docker JSON (should not happen)
    Skip_Long_Lines   On

# ─── FILTER 1 : route by stream ──────────────────────────────────────────────
# Splits bw.preprod.raw into bw.preprod.stdout and bw.preprod.stderr
[FILTER]
    Name         rewrite_tag
    Match        bw.preprod.raw
    Rule         $stream ^stdout$  bw.preprod.stdout false
    Rule         $stream ^stderr$  bw.preprod.stderr false
    Emitter_Name re_emitted_stream

# ─── FILTER 2 : route stdout → access or other ───────────────────────────────
# Access log pattern: VHOST REMOTE_ADDR - REQUEST_ID -
# Uses \s instead of literal spaces to avoid Fluent Bit config tokenization issues.
# All other stdout lines (ANSI banners, entrypoint messages, etc.) go to other.
# keep=false: all events re-emitted with new tag, nothing dropped.
[FILTER]
    Name         rewrite_tag
    Match        bw.preprod.stdout
    Rule         $log ^\S+\s+[0-9a-f.:]+\s+-\s+[a-f0-9]+\s+-  bw.preprod.access false
    Rule         $log .                                         bw.preprod.other  false
    Emitter_Name re_emitted_stdout

# ─── FILTER 3 : route stderr → modsec or error ───────────────────────────────
# ModSec serial audit boundaries: --HEX--A-- through --HEX--Z--
# ModSec inline alerts: lines starting with "ModSecurity:"
# All other stderr lines (nginx errors, BunkerWeb Python logs) go to error.
# Body lines between --A-- and --Z-- go to error (no multiline reconstitution in Phase 1).
[FILTER]
    Name         rewrite_tag
    Match        bw.preprod.stderr
    Rule         $log ^--[0-9a-f]+--[A-Z]--  bw.preprod.modsec false
    Rule         $log ^ModSecurity:           bw.preprod.modsec false
    Rule         $log .                       bw.preprod.error  false
    Emitter_Name re_emitted_stderr

# ─── OUTPUTS ─────────────────────────────────────────────────────────────────
# File plugin format note (Fluent Bit 5.2.2):
# Default format = "TAG: [TIMESTAMP, {RECORD}]" per line
# Valid Format values: plain, csv, ltsv, template
# "json_lines" and "json_stream" do NOT exist in 5.2.2.
#
# Rotation note: file plugin opens output file on each flush (no persistent FD).
# No postrotate signal needed. logrotate create directive is sufficient.

[OUTPUT]
    Name   file
    Match  bw.preprod.access
    Path   /var/log/eqima/
    File   access.json

[OUTPUT]
    Name   file
    Match  bw.preprod.other
    Path   /var/log/eqima/
    File   other.json

[OUTPUT]
    Name   file
    Match  bw.preprod.error
    Path   /var/log/eqima/
    File   error.json

[OUTPUT]
    Name   file
    Match  bw.preprod.modsec
    Path   /var/log/eqima/
    File   modsec.json