// The help of the page, in one place: the text of each view and tab, the terms of the protocol, and what to do when
// a request fails. The panel, the notes of the terms and the advice under an error all read it.

// A term of the protocol: its name and one short explanation.
export const TERMS = {
  instance: ['Device instance', 'The number of a device, from 0 to 4194302. It is unique on the whole site, and it stays when the address of the device changes.'],
  object: ['Object', 'One thing of a device: an input, an output, a value, a schedule, a log. Its identifier is a type and a number, such as analog-input,1.'],
  priority: ['Command priority', 'An output keeps one value for each of 16 priorities. The value at the highest priority (the lowest number) wins. 8 is the manual operator; 1 and 2 are for life safety; 6 is for minimum on and off times.'],
  release: ['Release', 'A release empties one priority. The output then takes the value of the next priority that has one, or its relinquish default.'],
  relinquishDefault: ['Relinquish default', 'The value of an output when no priority holds a command.'],
  statusFlags: ['State of a point', 'Four flags: in alarm, fault, overridden (a person holds it at the device) and out of service (the value does not come from the equipment).'],
  cov: ['Subscription', 'The device sends each change of a value by itself, for a limited time. A device without this service is read again and again.'],
  bbmd: ['BBMD', 'A device that carries broadcasts from one IP subnet to another. Each BBMD has a table with the other ones. Without it, a discovery finds only the devices of its own subnet.'],
  foreign: ['Foreign device', 'A device that registers at a BBMD for a limited time, to get the broadcasts of a subnet where it is not.'],
  network: ['Network number', 'Routers join BACnet networks. Each network has a number from 1 to 65534. A device behind a router has the number of its network and an address on it.'],
  notificationClass: ['Notification Class', 'The object that says who receives the alarms of a device: a list of recipients, each with its days, its hours and the transitions that it wants.'],
  transition: ['Transition', 'An alarm changes state in one of three ways: to off-normal (the alarm starts), to fault, and to normal (it ends). Each one is acknowledged alone.'],
  acknowledge: ['Acknowledge', 'It tells the device that a person saw the transition. It does not end the alarm: the cause must go away.'],
  processId: ['Process identifier', 'A number that the recipient of notifications chooses, to know what a notification is for. Use 0 when you do not know one.'],
  scheduleDefault: ['Schedule default', 'The value of the schedule when no time of the week and no exception applies.'],
  trendLog: ['Trend log', 'An object that keeps the values of a point with their times, at intervals or at each change. The device fills it without this page.'],
  snapshot: ['Snapshot', 'A file with every object and property of devices at one moment. Two snapshots show what changed. A snapshot can also be simulated.'],
  ede: ['EDE files', 'A set of CSV files that lists the points of devices: the usual way to give a point list to another company.'],
  epics: ['EPICS', 'A text that says what a device has: its services, its objects and their properties. Test tools read it.'],
  restart: ['Warm and cold start', 'A warm start restarts the program of the device and keeps its data. A cold start is the same as power off and on. What each one keeps depends on the product.'],
  communication: ['Communication control', 'It stops what the device sends for a time: only what it starts by itself, or all its answers too. It is used to make a network quiet during work.'],
  backup: ['Backup', 'The device gives its configuration as files. A restore writes them back. What the files hold depends on the product.'],
  group: ['Control group', 'A number that several devices share. One request writes values to the channels of each device that is a member, without an answer.'],
  hub: ['Hub', 'In BACnet Secure Connect each device opens a protected connection to one hub, which passes the messages on.']
};

// What can go wrong, how to know it from the message, and what to do. The first match gives the advice.
export const FAILURES = {
  nobody: [/no device answered|no answer to Who-Is/i, 'No device answers',
    'Look at the address and the broadcast address of this session in Settings. Then run the check of this network in Checks: it says what is wrong and how to correct it.'],
  silent: [/no I-Am|devicenotfound|device not found|no answer|did not answer|timeout|timed out/i, 'The device does not answer',
    'Check that the device has power and that its number or address is right, then measure its answer time in its Overview. A device on another subnet answers only through a BBMD, which this session takes at its start.'],
  denied: [/write-access-denied|access-denied|not writable/i, 'The device refuses the write',
    'This property cannot be written in this device, or the device accepts writes only from some addresses. Nothing changed.'],
  missing: [/unknown-object|unknown-property|no such object|does not have|not an object of/i, 'The object or the property is not there',
    'The device does not have it. Read the points again: the device can have changed since the last reading.'],
  value: [/value-out-of-range|invalid-data-type|datatype|not a value|cannot be read as|invalid-array-index/i, 'The value is not accepted',
    'Give a value of the right kind and in the limits of the point. A binary point takes active or inactive; a point with states takes the number or the text of a state.'],
  absent: [/unrecognized-service|optional-functionality-not-supported|service-request-denied|not supported|does not support|reject/i, 'The device does not have this service',
    'Many small devices do not have it. No setting of this page changes that; the other views still work.'],
  locked: [/read-only|refused: |safety rule|nobody confirmed/i, 'A safety rule stopped the request',
    'Nothing was sent. With the read-only lock, start the program again without it to send changes.'],
  busy: [/another command|another change|still runs|in use by/i, 'Another task uses the device',
    'Wait for its end in Activity, or stop it there, then try again.'],
  password: [/password/i, 'The device refuses the password',
    'The device protects its management with a password, and the one that it got is wrong. Nothing changed. Run the task again and type the password of this device; its installer has it.'],
  large: [/segmentation|too long|buffer-overflow|too large|apdu/i, 'The answer is too large',
    'The device cannot send it in one message. Read fewer points at one time.'],
  socket: [/address already in use|cannot open|cannot bind|in use on this computer/i, 'The address is in use',
    'Another program of this computer has this address and port. Choose a free port, or stop that program.'],
  file: [/cannot read the file|not a |unknown key|line [0-9]+|column [0-9]+/i, 'The file is not accepted',
    'The message names what is wrong, often with its line. Correct the file and choose it again.'],
  moved: [/changed since|is not the one|does not match the plan/i, 'The value changed before the send',
    'Nothing was sent, because the plan that you saw was not true any more. Review the change again.']
};

const ORDER = ['nobody', 'moved', 'locked', 'busy', 'denied', 'missing', 'value', 'password', 'large', 'socket', 'absent', 'silent', 'file'];

const R = 'reads';
const W = 'changes';
const L = 'here';

// The help of each place: what you see, what you can do (reads, changes, or stays on this computer), facts of the
// protocol, and the failures that are usual here.
export const HELP = {
  'site/devices': {
    see: ['Each device that answered: its number, its name, its product and its address.', 'A device that you open by its number or address is in the list too.'],
    can: [[R, 'Find devices', 'One broadcast question. Each device answers with its number. Nothing changes in a device.'], [R, 'Open', 'Opens a device by its number or its address, when it does not answer a broadcast.'], [L, 'The boxes of the list', 'Choose devices for the alarms, a check or a snapshot.']],
    know: ['A broadcast stays in its IP subnet. Devices of other subnets answer only when a BBMD carries it.', 'Two devices with the same number are a fault of the site. The discovery warns about it.'],
    fails: ['nobody', 'silent']
  },
  'site/networks': {
    see: ['The routers that answered, with the numbers of the networks behind each one.', 'The devices that have an object with the name that you look for.'],
    can: [[R, 'Find the routers', 'One broadcast question. Nothing changes.'], [R, 'Find', 'Finds a point by its name on the whole site, without opening each device.']],
    know: ['A device behind a router has a network number and an address on that network.', 'A name must be exact: a device answers only for the whole name of one of its objects.'],
    fails: ['nobody']
  },
  'site/report': {
    see: ['One report of the site: its devices, their vendors, the routers, and what looks wrong.'],
    can: [[R, 'Make the report', 'Reads the devices and changes nothing.'], [L, 'Save', 'Saves the report as a page for a browser or as text. It holds data of the site: look at it before you share it.']],
    know: ['The report also reads each device when "Names and products" is on. That takes longer on a large site.'],
    fails: ['nobody', 'silent']
  },
  'device/overview': {
    see: ['What the device is: vendor, model, versions and address.', 'What needs attention: its alarms, and the points that are in fault, overridden or out of service.', 'How many objects of each kind it has.'],
    can: [[R, 'Measure, Check the clock', 'The answer time of the device, and its clock compared with this computer.'], [W, 'Set the clock…', 'Sends the time of this computer. The device gives no answer to it.']],
    know: ['The number of the device stays when its address changes. Use the number in your documents.', 'A clock that is wrong makes the schedules and the times of the logs wrong.'],
    fails: ['silent', 'absent']
  },
  'device/points': {
    see: ['Each object of the device with its present value and its state.', 'At the right: the object that you opened, with all its properties.'],
    can: [[R, 'Live, the eye sign', 'Live reads the values again at intervals. The eye sign follows one point as it changes, in Watch.'], [W, 'Write…, Release…', 'Write a value at a priority, or release a priority. The dialog shows the value from before, and the change is in Changes with an undo.'], [W, 'More', 'Write another property, create an object or delete one. A delete has no undo.']],
    know: ['An output takes the value of the highest priority that holds one. A write at a lower priority changes nothing that you can see.', 'A value that is out of service does not come from the equipment.', 'Always release a manual command at the end of your work. Checks finds the ones that stay.'],
    fails: ['denied', 'value', 'missing', 'moved', 'silent']
  },
  'device/alarms': {
    see: ['The alarms that are active or not acknowledged, the objects that can raise one, the history that the device keeps, and who receives its alarms.'],
    can: [[R, 'Read again, Read', 'The active alarms, what can raise an alarm, and the alarm history.'], [W, 'Acknowledge…', 'Acknowledges one transition of an alarm. The device records your name. It has no undo.'], [W, 'Add a recipient, Remove…', 'Changes who receives the alarms of a Notification Class. The dialog shows the list before and after.']],
    know: ['To acknowledge says that a person saw the alarm. The alarm ends only when its cause goes away.', 'A device sends an alarm only to the recipients of its Notification Class. To get them in "As they come", add this computer there.'],
    fails: ['absent', 'denied', 'silent']
  },
  'device/schedules': {
    see: ['The week of a schedule as a calendar, its exceptions, and the value outside these times.'],
    can: [[R, 'The list', 'A click on a schedule reads its week and its exceptions.'], [W, 'Change the schedule', 'Change the week or the exceptions as text. The dialog shows the write before it goes.']],
    know: ['An exception wins over the week on its dates. A value "null" in the week ends a period: the schedule default applies.', 'The schedule writes its value to its targets at a priority of its own.'],
    fails: ['denied', 'value', 'silent']
  },
  'device/trends': {
    see: ['The records of a log as a line and as a table, the newest first.'],
    can: [[R, 'Read again', 'The last records, or the records between two times.'], [L, 'Save CSV', 'Saves the records for a spreadsheet.']],
    know: ['The device fills the log by itself. This page only reads it.', 'A log can stop when it is full, or replace its oldest records.'],
    fails: ['absent', 'large', 'silent']
  },
  'device/checks': {
    see: ['Checks of this one device: its health, the commands that stay in its outputs, and how it follows the protocol.'],
    can: [[R, 'Check, Look for them, Check the device', 'The health, the commands that stay and the check of the protocol only read.'], [W, 'Release…', 'Releases a command that stays, from the list.'], [W, 'Review the plan…', 'The check of the writes changes the device: use it on a bench only. It puts the values back at its end.']],
    know: ['A report of a check holds names and addresses of the site. Look at it before you share it.'],
    fails: ['silent', 'absent', 'busy']
  },
  'device/maintenance': {
    see: ['The work on the device as a whole: its backup, a restart, its communication, its files and its objects.'],
    can: [[W, 'Back up…, Restore…, Restart…, Communication, Messages', 'Each one changes the device, and most of them stop its control for a moment. You type the name of the device to confirm.'], [R, 'Read the file, Write the text', 'A file of the device, or the text that says what the device supports.']],
    know: ['Take a backup before a restore or a change of the configuration.', 'What a warm start and a cold start keep depends on the product. Read its manual first.', 'BACnet/IP sends the password of the device in clear text.'],
    fails: ['password', 'absent', 'busy', 'silent']
  },
  'watch': {
    see: ['Each point that you follow: its last value, when it came, and its line over time.'],
    can: [[R, 'Watch', 'Follows points of a device. The page subscribes to their changes, or reads them again and again when the device has no subscriptions.'], [L, 'Stop, Save the values', 'Stop a watch when you do not need it: a device has few subscriptions. Then save its values as a file.']],
    know: ['An analog value comes only when it changes by more than its increment, which is set in the device.', 'The watch goes on when you leave this view. It ends with the program.'],
    fails: ['silent', 'absent', 'busy']
  },
  'alarms/active': {
    see: ['The alarms that are active or not acknowledged, of the devices that you chose or of all of them.'],
    can: [[R, 'Read the alarms', 'Each device gets one request.'], [W, 'Acknowledge…', 'Acknowledges one transition. The device records your name. It has no undo.']],
    know: ['Each transition of an alarm is acknowledged alone: the start, a fault, and the return to normal.', 'Some devices have no service to list their alarms. They are named under the table.'],
    fails: ['absent', 'silent']
  },
  'alarms/live': {
    see: ['The alarms and events that devices send to this computer, as they come.'],
    can: [[R, 'Listen', 'Shows each alarm as it comes. This computer answers the devices that want a confirmation, and changes nothing.']],
    know: ['A device sends its alarms only to the recipients of its Notification Class. Add this computer there, in the Alarms tab of the device.', 'Nothing comes while no alarm changes state.'],
    fails: ['socket']
  },
  'checks/network': {
    see: ['The settings of this session and what the network answers, one line for each check, with what to correct.'],
    can: [[R, 'Check again', 'Sends one broadcast question and changes nothing.']],
    know: ['The broadcast address is the one of your network interface, not the address of a device.', 'A firewall of this computer can stop the answers: the UDP port of BACnet is 47808.'],
    fails: ['nobody', 'socket']
  },
  'checks/health': {
    see: ['Each device with its answer time, the drift of its clock and the size of its messages, and what is out of limits.'],
    can: [[R, 'Check', 'Checks the devices that you chose, or all of them.']],
    know: ['A device that answers slowly makes every reading of it slow. Look at its network segment first.'],
    fails: ['nobody', 'silent']
  },
  'checks/clocks': {
    see: ['The time of each device and its difference from this computer.'],
    can: [[R, 'Check the clocks', 'Reads the time of each device.'], [W, 'Review the change…', 'Sends the time of this computer. With "every device", it is one broadcast: no device answers, and there is no undo.']],
    know: ['Check that the clock of this computer is right before you send it.', 'Some devices take the time only from one time master. They ignore the others.'],
    fails: ['silent', 'absent']
  },
  'checks/overrides': {
    see: ['The outputs that hold a command at a priority, are overridden at the device, or are out of service.'],
    can: [[R, 'Look for them', 'Reads the commands of the devices that you chose.'], [W, 'Release…', 'Releases one command from the list. The dialog shows what the output takes then.']],
    know: ['A manual command that stays after the work hides the automatic control. This is the most usual fault after commissioning.', 'Priority 8 is the manual operator. Add other priorities to flag them too.'],
    fails: ['silent', 'denied']
  },
  'checks/checkout': {
    see: ['The progress of a checkout plan and its report.'],
    can: [[W, 'Review the plan…', 'Runs a plan: it commands each point, reads it back and releases it. The plan moves real equipment.'], [L, 'Save', 'Saves the report for the file of the site.']],
    know: ['A plan is a text file that lists the points and the values to try. Stopping the plan releases what it holds.'],
    fails: ['file', 'denied', 'busy', 'silent']
  },
  'compare/snapshots': {
    see: ['Snapshots that you took or uploaded, and the differences of two of them.'],
    can: [[R, 'Take a snapshot', 'Reads every object of the devices into one file.'], [R, 'Compare', 'Compares two snapshots, or one with the devices as they are now.']],
    know: ['Take a snapshot before and after a piece of work: the difference is the record of what changed.', 'Values that always move, such as measured temperatures, can be left out of a comparison.'],
    fails: ['silent', 'large', 'file']
  },
  'compare/ede': {
    see: ['The point list of devices as EDE files, and what is wrong in a set or different between two.'],
    can: [[R, 'Export', 'Reads the points of devices and writes them as an EDE set.'], [L, 'Check the set, Compare', 'Checks a set, or compares two. Nothing goes to the network.']],
    know: ['An EDE set has one main file and optional files for states and units. Upload them together.'],
    fails: ['file', 'silent']
  },
  'commission/new': {
    see: ['The two requests that give a new device its number.'],
    can: [[W, 'Review the change…', 'Gives a device its number, and its address on its network when it has none.'], [W, 'Review the request…', 'Announces a device that has no number, as the device itself does.']],
    know: ['A new device is known by its vendor number, its model and its serial number.', 'These requests are broadcasts. No device answers them, and there is no undo.'],
    fails: ['absent']
  },
  'commission/groups': {
    see: ['One write to the channels of a control group.'],
    can: [[W, 'Review the change…', 'Writes values to the channels of a group, in one device or in every member. No device answers, and there is no undo.']],
    know: ['Each member device has Channel objects with the number of the group. The write goes to the points behind them.'],
    fails: ['absent']
  },
  'network/bbmd': {
    see: ['The broadcast table of a BBMD, and the foreign devices that are registered at it.'],
    can: [[R, 'Read the tables', 'Reads both tables of a BBMD.'], [W, 'Remove…, Add BBMDs, Replace the whole table', 'The dialog shows the table before and after, and you type the address to confirm.']],
    know: ['The BBMDs of a site must all have the same table. A wrong table cuts whole subnets off.', 'A registration of a foreign device ends by itself after its time.'],
    fails: ['silent', 'denied']
  },
  'network/authorization': {
    see: ['What an authorization server answers to a request for a token.'],
    can: [[R, 'Ask for a token', 'The page never shows its signature; the token stays in a file on this computer.']],
    know: ['Only recent devices have this service. Most sites do not use it.'],
    fails: ['absent', 'silent']
  },
  'simulate/devices': {
    see: ['The simulated devices that run on this computer, with their address and their log.'],
    can: [[L, 'Start', 'Starts devices from an EDE set or a snapshot. They answer on the network like real ones.'], [L, 'Stop', 'Stops them, here or in Activity.']],
    know: ['Never run a simulation on the network of the real devices: the numbers would be there twice.', 'A simulated device refuses every write, unless you name the addresses that may write.'],
    fails: ['socket', 'file']
  },
  'simulate/serve': {
    see: ['The configurations that were named at the start of the program, and the device that each one makes.'],
    can: [[L, 'Check, Start', 'Checks a configuration without starting it, or starts it.']],
    know: ['A configuration can run programs of this computer. That is why the page runs only the ones that were named at the start.'],
    fails: ['socket', 'file']
  },
  'simulate/bbmd': {
    see: ['A BBMD that runs on this computer, for a test network.'],
    can: [[L, 'Start', 'Starts a BBMD with the other BBMDs of the test. Say how many foreign devices it takes.']],
    know: ['One BBMD for each subnet. Two on one subnet make each broadcast come twice.'],
    fails: ['socket']
  },
  'simulate/sc': {
    see: ['Test certificates, and a hub of BACnet Secure Connect that runs on this computer.'],
    can: [[L, 'Make the certificates', 'Makes test certificates. They stay on this computer, and the page never shows a key.'], [L, 'Start', 'Starts a hub with them.']],
    know: ['Test certificates are for a bench. Never put them on a site network.'],
    fails: ['socket', 'file']
  },
  'changes/record': {
    see: ['Each change that this program sent from this computer: when, to what, the value before and the value sent.'],
    can: [[W, 'Undo this session…', 'Writes the values from before again. The dialog shows each write.'], [R, 'The list', 'The changes sent from this computer, the newest first.']],
    know: ['A request to every device, a deleted object and a restart have no value from before: an undo does not cover them.', 'The record is a file of this computer. A device can keep its own audit log: see the next tab.'],
    fails: ['moved', 'denied', 'silent']
  },
  'changes/devices': {
    see: ['The records of the audit log that a device keeps itself.'],
    can: [[R, 'Read', 'Reads the records of an Audit Log object.'], [W, 'Review the report…', 'Sends a record to the audit log of a device.']],
    know: ['Only recent devices keep an audit log.'],
    fails: ['absent', 'silent']
  },
  'settings/session': {
    see: ['The settings of this run of the program: what you can change here, and what was fixed at its start.'],
    can: [[L, 'Use these settings', 'Changes the timeout and the retries of the requests, and what the notes of a task hold.']],
    know: ['The network address, the site profile and the read-only lock are fixed at the start, so that no page can change them.'],
    fails: []
  },
  'settings/profiles': {
    see: ['The site profiles of this computer. A profile holds the network settings of one site.'],
    can: [[L, 'Add the profile, Show, Use by default, Remove…', 'A profile holds the network settings and the names of a site. The default one is for the command line: this page keeps the profile of its start.']],
    know: ['This page keeps the site of its start. Start the program again to work on another site.'],
    fails: ['file']
  },
  'settings/agents': {
    see: ['How an AI agent uses this program, and the skills that teach it.'],
    can: [[L, 'The copy sign, Install, Remove', 'Copy the command that the agent starts. Install, update or remove the skills: the dialog shows each file first.']],
    know: ['An agent reads only, unless you allow writes and the site profile lists what it may write.'],
    fails: []
  },
  'settings/shell': {
    see: ['The completion script for your shell, and the reference of each command.'],
    can: [[L, 'Write the script, the filter', 'Write the completion script of your shell, or search the reference of the commands.']],
    know: ['Each result of this page shows its command line, ready to copy into a script.'],
    fails: []
  },
  'settings/about': {
    see: ['The versions of this program and of the software in this page, and the licences.'],
    can: [], know: [], fails: []
  },
  'activity': {
    see: ['Each task that this page started: what runs, what ended and how.'],
    can: [[L, 'Stop, a click on a task', 'Stop a task that runs. Open one to see its result and its notes again.']],
    know: ['A task goes on when you close the browser. It ends with the program.', 'Only one task changes devices at a time. Tasks that read run together.'],
    fails: ['busy']
  }
};

export function helpOf(view, tab) {
  return HELP[tab ? view + '/' + tab : view] || HELP[view] || null;
}

// What to do about an error: one sentence, or nothing when the message says it all. The usual failures of the view
// are tried first.
export function advice(error, view) {
  const text = typeof error === 'string' ? error : error ? JSON.stringify(error) : '';
  if (!text) {
    return null;
  }
  const usual = (HELP[view] || {}).fails || [];
  const key = [...usual, ...ORDER].find((k) => FAILURES[k][0].test(text));
  return key ? FAILURES[key][2] : null;
}

// The usual failures of a view, for the panel: what happens, and what to do.
export function failures(view) {
  return ((HELP[view] || {}).fails || []).map((k) => [FAILURES[k][1], FAILURES[k][2]]);
}

export const KINDS = { [R]: 'reads only', [W]: 'changes the device', [L]: 'this computer' };

// The keys of the page, for the last part of the help.
export const KEYS = [['/', 'go to the filter of the list'], ['Ctrl+K or Cmd+K', 'search a view, a device, a point or a term'], ['?', 'open or close this help'], ['Esc', 'close a pane, a dialog or the search']];
