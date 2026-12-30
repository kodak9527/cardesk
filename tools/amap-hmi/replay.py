"""Check necessary fallback conditions only. CSV does not contain coordinates."""
import csv,sys
with open(sys.argv[1]) as f:
    rows=list(csv.DictReader(f))
moving=0
eligible=0
stale=0
for row in rows:
    age=int(row['gps_age_ms'])
    step=int(row['hmi_step_m'])
    moving=moving+1 if 1<=step<=55 else 0
    if age>=3000:
        stale+=1
        if moving>=2:
            eligible+=1
print(len(rows), 'samples;',stale,'stale;',eligible,'moving and stale')
assert eligible<=stale
