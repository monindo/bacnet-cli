# Work with devices in a browser

Use `bacnet ui` to do the work of the command in a web browser: find devices, read and watch values, write, follow alarms,
commission, compare and simulate. The page asks for your confirmation before each change of a device.

The page runs on your computer only. It uses the same network settings, site profile and safety rules as the other
commands.

## Open the page

1. Start the page with the settings of your site:

```
bacnet --site plant ui
```

2. Read the address that the command writes. It holds the key of this session:

```
http://127.0.0.1:52817/?token=3f9c…
ui: open the address above in a browser of this computer. It holds the key of this session: do not share it.
```

3. Open the address in a browser of the same computer.

4. Press Ctrl+C in the terminal to stop. The address stops working, and all tasks stop.

To use a fixed port, give `--listen 127.0.0.1:8080`. The command refuses an address that is not a loopback address. To make
sure that nobody changes a device from the page, add `--read-only`. The page cannot turn this lock off.

## Find your way

The page follows your work, not the commands. The bar at the left has three parts.

| Part | View | What you do there |
|---|---|---|
| **Operate** | **Site** | find the devices and the routers, find a point by its name, make the site report |
| | **Device** | one device: what it is, its points, alarms, schedules, trends, checks and maintenance |
| | **Watch** | follow values as they change, with a chart |
| | **Alarms** | read the active alarms of many devices, and see the alarms as they come |
| **Engineer** | **Checks** | test this network, check the health and the clocks, find commands that stay, run a checkout plan |
| | **Compare** | snapshots and EDE files |
| | **Commission** | give a number to a new device, command a control group |
| | **Network** | the tables of a BBMD, an authorization token |
| **This computer** | **Simulate** | simulated devices, `serve`, a test BBMD, a test BACnet/SC hub |
| | **Changes** | the changes sent from this computer, undo, the audit log of a device |
| | **Settings** | the session, site profiles, agent skills, the reference of the commands |

The bar at the top shows the open device, the lock of the changes and **Activity**: each task of this session, with its
result. The version of the command is at the foot of the bar at the left.

- Press Ctrl+K (Cmd+K on a Mac) to go to a view, a device, a point or a term by its name.
- Press `/` to go to the filter of a list.
- Press Esc to close the pane of a point.

## Get help in the page

- Read the sentence under each title. It says what the action does, and whether it only reads or changes the device.
- Click the **(i)** sign next to a term to read what the term means.
- Click **?** in the top bar, or press `?`, to open the help of the view. It says what you see, what you can do, what is
  good to know, and what to do when a task fails.
- When a task fails, read the lines under the error. They say the probable cause and what to try.

## Read a device

1. Open **Site**, then click **Find devices**. For a device that does not answer, type its number, its address or `@`
   and its name in **Open by number or address**, then click **Open**.
2. Click a device. **Overview** shows what the device is, what it has, and what needs attention.
3. Click the tab **Points** to list the objects, with their present values and states.
4. Type in the filter, or click a kind such as **Inputs**, to show only a part of the points.
5. Turn on **Live** to read the values again every 10 seconds.
6. Click a point to read all its properties in the pane at the right. A commandable point also shows its commands.
7. Click the tab **Trends** to read a log. The page draws the numeric values. For a Trend Log Multiple, it draws the first
   8 members, one chart for each.

To follow some points as they change, click the eye sign of each one, then open **Watch**.

## Read and acknowledge the alarms

1. Open a device, then click the tab **Alarms**. The page lists the active alarms, and the changes that wait for an
   acknowledgement.
2. Type your name in **Acknowledge as**. The device records it.
3. Click **Acknowledge to-offnormal…**, or the button of another change.
4. Read the question, then click **Send**, or **Cancel** to send nothing.

The same tab shows who receives the alarms, which objects can raise an alarm, and the alarm history of the device. Many
devices do not have the service that lists the objects.

To read the alarms of many devices, open **Alarms**. To see the alarms as they come, click its tab **As they come**, then
**Listen**. A device sends its alarms only to its recipients.

## Write a value

1. Open a device, click the tab **Points**, then click a commandable point.
2. Type the new value, such as `21.5`, `active` or `null`.
3. Choose a write priority. The page never chooses one for you.
4. Click **Write…**. The page reads the value before, and shows the change.
5. Read the change, then click **Send**, or **Cancel** to send nothing. The result shows under the button.

To remove a command, click **Release…** next to its priority, then confirm. The page says which value applies after it.

To take changes back, open **Changes**, then click **Undo this session…** next to them. The page shows what it writes
first.

A button whose name ends with **…** changes a device. The page always shows the change and waits for your answer before
it sends anything.

## Change a schedule

1. Open a device, then click the tab **Schedules**. The page shows the week and the exceptions of the schedule.
2. Open **Change the schedule** and edit the text.
3. Click **Review the change…**, compare both weeks, then click **Send**.

## Check a site

1. Open **Site**, then select devices in the list.
2. Click **Check their health** or **Check their clocks**. The page opens **Checks** with these devices.
3. Click the button of the check. The result has one line for each device, with a button to open it.

To check each device of the network, open **Checks**, then choose **Every device that answers**. The tab **Overrides**
finds the commands that stay, and the tab **Checkout plan** runs a plan.

The tab **Checks** of a device has the same checks for this device, and two more: how it follows the protocol, and which
writes it accepts.

## Make a change that is hard to take back

For a restart, a delete, a restore, a BBMD table, a write check or a request to every device, the page also asks you to
type the device or `every device`.

A device can need a password. The page uses the one of the site profile or of the environment. If there is none, the page
asks for it when the task needs it. `bacnet ui` does not keep it.

A long task, such as a checkout, can ask a question while it runs. The page shows the question in each view. Without an
answer after 5 minutes, the answer is no.

## Give and save files

- Where a task needs a file, click **Upload…**, or choose a file that another task of this session made. For example,
  take a snapshot, then choose it in **Compare**.
- When a task makes files, click the **Save** button under its result.

`bacnet ui` deletes its copies when it stops. Save what you want to keep. Test certificates, tokens and the states of simulated
devices are different: they stay in a private directory of this computer. **Settings**, **This session** shows it.

## Run a `serve` configuration

A `serve` configuration can start programs, so the page runs only the files that you name at the start:

```
bacnet --site plant ui --serve-config serve.yaml
```

Then open **Simulate**, **Serve a configuration**, and choose the file. Repeat the option for more files. Give the service
an address or a port that the page does not use.

## Follow and stop the tasks

Each reading and each change of the page is one task. A task is one command of `bacnet`.

1. Click **Activity** in the top bar to see the tasks of this session, with their results and notes.
2. Click a task, then open **Command line** to see the command. Copy it to run it in a terminal.
3. Click **Stop** to end a task that runs. The command first finishes its duty: for example, a checkout releases its commands.

The tasks stay in the list when you load the page again. A task that runs goes on when you close the page.

## Use the page from another computer

The page accepts connections from the same computer only. To use it from another computer, open an SSH tunnel to
the computer that runs it:

1. On the computer that runs `bacnet ui`, start the page on a fixed port:

```
bacnet --site plant ui --listen 127.0.0.1:8080
```

2. On your computer, open the tunnel:

```
ssh -L 8080:127.0.0.1:8080 user@192.0.2.20
```

3. On your computer, open the address that `bacnet ui` wrote. Its port is 8080.

## Related

- [Safety rules](../explanation/safety.md#the-web-page): how the page protects the session and the changes.
- [Use a site profile](use-a-site-profile.md): the network settings, the aliases and the read-only lock.
- [Commands](../reference/commands.md): the options of `ui`.
- [Limits](../reference/limits.md): the tasks, the files and the waits of `ui`.
