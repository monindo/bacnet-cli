# Run a checkout plan

A checkout plan commands each output, waits, and checks the feedback. At the end, the command gives the control
back: it relinquishes each command that it sent. Use it for a point-to-point checkout, or to show that a list of
points works.

A checkout moves real equipment. Make sure that the site is ready and that the people on site know.

## Write the plan

1. Write `plan.yaml`. The format is in [Checkout plan](../reference/checkout-plan.md):

```yaml
site: plant
defaults: { priority: 8, settle: 10s }
points:
  - name: "AHU-1 heating valve"
    command: { device: 1001, object: analog-output:1, value: 50 }
    expect:  { device: 1001, object: analog-input:7, min: 40, max: 60 }
  - name: "AHU-1 supply fan"
    command: { device: 1001, object: binary-output:1, value: active }
    expect:  { device: 1001, object: binary-input:1, value: active }
```

2. Check the plan. The dry run finds every device and object, and lists the commands. It sends nothing:

```
bacnet --site plant --dry-run checkout plan.yaml
```

## Run the plan

3. Run it. The command asks one question for the whole plan. `--report` writes an HTML report, `--junit` a JUnit
   report for a test tool:

```
bacnet --site plant checkout plan.yaml --report checkout.html --junit checkout.xml
```

```
POINT  STATUS  SECONDS  WHAT                                                                                                      DETAIL
1      pass    12.4     AHU-1 heating valve: command analog-output,1 of device 1001 = 50 at priority 8, expect analog-input,1 ...
2      pass    3.1      AHU-1 supply fan: command binary-output,1 of device 1001 = active at priority 8, expect binary-input,1 ...
2 passed, 0 failed, 0 errors, 0 not run; 2 commands relinquished
```

4. To stop the run, press Ctrl+C. The command still relinquishes each command that it sent, and writes the
   reports.

5. Check that no value stays at the priority of the plan:

```
bacnet --site plant --read-only audit overrides 1001 --priorities 8
```

## Read the result

- Exit code 0: every point passed and every command was relinquished.
- Exit code 6: a point failed, or a relinquish failed. The report gives what was read for each point. When a
  relinquish failed, a value stays at the priority of the plan: release it by hand with `relinquish`.
- Each request is in the audit trail: `bacnet audit log`.
