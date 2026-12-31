# First start (unpacks into an empty home) and second start of each packed program, taking turns.
import os, shutil, statistics, subprocess, sys, tempfile, time

programs = sys.argv[1:]
times = {(p, n): [] for p in programs for n in ("first", "second")}
for _ in range(5):
    for program in programs:
        home = tempfile.mkdtemp()
        note = os.path.join(home, "Notes.md")
        with open(note, "w") as f:
            f.write("# Notes\n")
        # Without a home of the product's, a single file unpacks into apps beside itself.
        copy = shutil.copy(program, home)
        env = dict(os.environ, HOME=home, USERPROFILE=home, JAVA_TOOL_OPTIONS="-Dditto.ide.gradle.read=false")
        for n in ("first", "second"):
            start = time.perf_counter()
            run = subprocess.run([copy, "--timed", "--quit-after", "1", note], env=env, capture_output=True, text=True, errors="replace", timeout=180)
            times[program, n].append(time.perf_counter() - start)
            if run.returncode != 0:
                sys.exit(f"{program} ended with {run.returncode}\n{run.stdout}{run.stderr}")
        unpacked = os.path.join(home, "apps")
        if not os.path.isdir(unpacked):
            sys.exit(f"{program} did not unpack into {unpacked}")
for (program, n), t in times.items():
    print(f"RESULT {program} {n} start: median {statistics.median(t):.2f} s of {[round(x, 2) for x in t]} (includes the 1 s it stays open)")
