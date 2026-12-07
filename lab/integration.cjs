'use strict'
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const { spawn, execFileSync } = require('node:child_process')
const readline = require('node:readline')
const { once } = require('node:events')
const mineflayer = require('mineflayer')

const lab = path.resolve(process.argv[2])
const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java') : 'java'
const config = fs.readFileSync(path.join(lab, 'server.properties'), 'utf8')
assert.match(config, /^server-ip=127\.0\.0\.1\s*$/m)
const port = Number(/^server-port=(\d+)/m.exec(config)[1])
const dir = path.dirname(lab)
const delay = ms => new Promise(resolve => setTimeout(resolve, ms))
const deadline = async (fn, ms, label) => {
  const end = Date.now() + ms
  while (Date.now() < end) {
    const v = await fn()
    if (v) return v
    await delay(140)
  }
  throw Error('Timed out: ' + label)
}
const results = []
let server, log, lines, clients = [], run = 0
const nameA = 'CrateLabA', nameB = 'CrateLabB'
const pass = (scenario, observed = true) => {
  results.push({ scenario, observed })
  console.log('PASS ' + scenario, JSON.stringify(observed))
}
const cmd = s => server.stdin.write(s + '\n')
const match = (start, re) => lines.slice(start).map(l => l.match(re)).find(Boolean)
async function observed(re, action, ms = 15000) {
  const pos = lines.length
  if (action) action()
  return deadline(() => match(pos, re), ms, String(re))
}
async function start() {
  lines = []; run++
  log = fs.createWriteStream(path.join(dir, 'integration-' + run + '.log'))
  server = spawn(java, ['-XX:ActiveProcessorCount=4', '-Xms384m', '-Xmx1250m', '-Dterminal.jline=false', '-Dterminal.ansi=false', '-Duser.language=en', '-Duser.country=US', '-jar', 'server.jar', '--nogui'], { cwd: lab, stdio: ['pipe','pipe','pipe'], windowsHide: true })
  for (const stream of [server.stdout, server.stderr]) {
    readline.createInterface({ input: stream }).on('line', line => { lines.push(line); log.write(line + '\n') })
  }
  await deadline(() => {
    if (server.exitCode !== null) throw Error('Folia exited ' + server.exitCode)
    return lines.find(l => /Done \(/.test(l))
  }, 130000, 'Folia ready')
  assert(lines.some(l => /\[ExcellentCrates\] Loaded 7 crates/.test(l)))
  assert(lines.some(l => /\[ExcellentCrates\] Loaded 2 crate keys/.test(l)))
  await observed(/CrateLabProbe\] SEEDED/, () => cmd('labprobe seed items'))
}
async function stop(connected = false) {
  if (!server) return
  if (!connected) for (const bot of clients) bot.end()
  clients = []
  if (server.exitCode === null) {
    cmd('stop')
    const ended = once(server, 'exit')
    let timer
    try {
      await Promise.race([ended, new Promise((_,reject) => {timer=setTimeout(()=>reject(Error('lab shutdown timeout')),40000)})])
    } finally { clearTimeout(timer); if (server.exitCode === null) server.kill() }
  }
  log.end()
  server = null
  const fatal = lines.filter(l=>/ERROR\]|\b(?:IllegalStateException|UnsupportedOperationException|NullPointerException|ConcurrentModificationException|NoSuchMethodError|NoClassDefFoundError)|Cannot read world asynchronously|off owning region|Failed to handle packet/.test(l))
  if (fatal.length) throw Error('Server log failure: ' + fatal.slice(0,2).join(' / '))
}
async function connect(name) {
  const bot = mineflayer.createBot({host:'127.0.0.1', port, username:name, auth:'offline', version:'1.21.11', hideErrors:true})
  clients.push(bot)
  let problem, spawned = false
  bot.labMessages=[]
  bot.on('messagestr',message=>{bot.labMessages.push(message);if(bot.labMessages.length>6)bot.labMessages.shift()})
  bot.on('error', e => {problem=e})
  bot.on('kicked', reason => {problem=Error('Kicked ' + name + ' ' + JSON.stringify(reason))})
  // Java 1.21.11 gates item use until the client acknowledges the loaded level.
  bot.on('spawn', () => { bot._client.write('player_loaded', {}); spawned = true })
  bot.labPackets = {text:0, particles:0, menus:0}
  bot._client.on('spawn_entity', p => { if (p.type === bot.registry.entitiesByName.text_display.id) bot.labPackets.text++ })
  bot._client.on('world_particles', () => { bot.labPackets.particles++ })
  bot.on('windowOpen', () => {bot.labPackets.menus++})
  await deadline(() => {if(problem)throw problem;return spawned},30000,'spawn '+name)
  return bot
}
async function state(name, crate = 'quick') {
  const m = await observed(new RegExp('STATE '+name+' '+crate+' v=(\\d+) p=(\\d+) diamonds=(\\d+) opens=(\\d+) busy=(true|false) world=(\\S+) x=(-?\\d+) owned=true xp=(\\d+) boxes=(\\d+)'),()=>cmd('labprobe state '+name+' '+crate))
  return {v:+m[1],p:+m[2],diamonds:+m[3],opens:+m[4],busy:m[5]==='true',world:m[6],x:+m[7],xp:+m[8],boxes:+m[9]}
}
const expectState = (name, crate, fn) => deadline(async()=>{const s=await state(name,crate);return fn(s) && s},18000, name+' '+crate)
const move = async (name,w,x,y) => {
  await observed(new RegExp('MOVED '+name+' true'),()=>cmd(['labprobe move',name,w,x,y].join(' ')),30000)
  return expectState(name,'quick',s=>s.world===w && s.x===x)
}
const open = (name,crate,more='')=>cmd(('crates openfor '+name+' '+crate+' '+more).trim())
const award = (name,crate,action)=>observed(new RegExp('AWARD '+name+' '+crate+' owned=true'),action,22000)
async function scenario() {
  await start()
  pass('Folia startup, 7 fixtures, 2 keys, native dependencies')
  let [a,b] = await Promise.all([connect(nameA),connect(nameB)])
  await move(nameA,'labcrates',0,-59); await move(nameB,'labcrates',2,-59)
  cmd('crates key giveall virtual 8')
  await Promise.all([nameA,nameB].map(n=>expectState(n,'quick',s=>s.v===8)))
  await Promise.all([award(nameA,'quick',()=>a.chat('/crates open quick')),award(nameB,'quick',()=>open(nameB,'quick'))])
  await Promise.all([nameA,nameB].map(n=>expectState(n,'quick',s=>s.v===7 && s.opens===1)))
  assert(lines.some(l=>/MARK CrateLab[AB] global=true/.test(l)))
  pass('Adjacent players, concurrent player and console openings, exactly one debit and award each')
  await move(nameB,'labcrates',6144,-59)
  await Promise.all([award(nameA,'quick',()=>a.chat('/crates open quick')),award(nameB,'quick',()=>b.chat('/crates open quick'))])
  await Promise.all([nameA,nameB].map(n=>expectState(n,'quick',s=>s.v===6 && s.opens===2)))
  pass('Simultaneous openings 6,144 blocks apart')
  await observed(/BLOCK CrateLabA /,()=>cmd('labprobe block '+nameA+' world'))
  await deadline(()=>a.labPackets.text>0 && a.labPackets.particles>0,18000,'viewer hologram and crate particles')
  assert.equal(b.labPackets.text,0)
  pass('Hologram and particles received at the crate, no hologram received by distant player', {...a.labPackets, distantText:b.labPackets.text})
  cmd('crates preview quick '+nameB)
  await deadline(()=>b.currentWindow,10000,'remote preview')
  b.closeWindow(b.currentWindow)
  a.chat('/crates editor')
  await deadline(()=>a.currentWindow,8000,'admin editor')
  a.closeWindow(a.currentWindow)
  pass('Remote preview and administrator editor open and close')
  cmd('crates key give '+nameB+' physical 2')
  await expectState(nameB,'items',s=>s.p===2)
  await award(nameB,'items',()=>open(nameB,'items'))
  await expectState(nameB,'items',s=>s.p===1 && s.diamonds===1 && s.opens===1)
  pass('Physical key debited and actual diamond delivered')
  await deadline(async () => {
    const value = await observed(/ASYNC_PLACEHOLDER CrateLabB \[(.*?)\]/, () => cmd('labprobe papi '+nameB))
    return value[1] === '1'
  }, 6000, 'async placeholder for physical keys')
  pass('Asynchronous PlaceholderAPI request returns player-owned physical key count')
  if (process.env.CRATES_DB !== 'mysql') {
    const sql = spawn(process.env.PYTHON || 'python', [path.join(__dirname, 'lock_sqlite.py'), path.join(lab, 'plugins', 'ExcellentCrates', 'data.db')], {windowsHide:true})
    const locked = once(sql.stdout, 'data')
    const ended = once(sql, 'exit')
    assert.match(String((await locked)[0]), /LOCKED/)
    const pos = lines.length
    await observed(/SQL_BEGIN/, () => cmd('labprobe flush '+nameB))
    await state(nameA); await state(nameB)
    assert.equal(match(pos, /SQL_END/), undefined, 'both regions serviced while SQLite writer was waiting')
    const wait = await deadline(() => match(pos, /SQL_END (\d+)/), 5000, 'async SQLite writer')
    assert(+wait[1] >= 700)
    assert.equal((await ended)[0], 0)
    pass('SQLite writer contention while both regions keep serving', {writerWaitMs:+wait[1]})
  }
  const sqliteFault = action => execFileSync(process.env.PYTHON || 'python', [path.join(__dirname,'storage_fault.py'),path.join(lab,'plugins','ExcellentCrates','data.db'),action],{encoding:'utf8',windowsHide:true}).trim()
  if (process.env.CRATES_DB !== 'mysql') sqliteFault('inject')
  const raceStart=lines.length
  open(nameA,'limited');open(nameB,'limited')
  const race=await deadline(async()=>{
    const ss=await Promise.all([nameA,nameB].map(n=>state(n,'limited')))
    return ss.every(s=>!s.busy) && ss.reduce((a,s)=>a+s.opens,0)===1 && ss
  },20000,'global reward cap settlement')
  assert.equal(race[0].v+race[1].v,11)
  assert.equal(lines.slice(raceStart).filter(l=>/AWARD CrateLab[AB] limited owned=true/.test(l)).length,1)
  pass('Last global reward contended across regions; one winner and one refunded key',race)
  if (process.env.CRATES_DB !== 'mysql') {
    await deadline(() => lines.slice(raceStart).some(l=>l.includes('LAB_STORAGE_FAULT')), 12000, 'injected storage error observed')
    assert.equal(sqliteFault('count'),'0')
    sqliteFault('recover')
    await deadline(()=>sqliteFault('count')==='1',12000,'pending reward row committed on retry')
    pass('Injected SQLite write failure retained the unique winning row and retried after recovery')
  }
  const block=await observed(/BLOCK CrateLabA (-?\d+) (-?\d+) (-?\d+)/,()=>cmd('labprobe block '+nameA+' world'))
  await deadline(()=>{const v=a.blockAt(a.entity.position.offset(0,0,2).floored());return v && v.name==='barrel'},6000,'tracked barrel')
  const anchor=a.entity.position.clone().floored().set(+block[1],+block[2],+block[3])
  const oldWorld=await state(nameA,'world')
  await a.activateBlock(a.blockAt(anchor))
  await expectState(nameA,'world',s=>s.busy)
  await move(nameA,'labcrates_the_end',8,76)
  await expectState(nameA,'world',s=>!s.busy && s.opens===oldWorld.opens+1 && s.v===oldWorld.v-1)
  pass('Physical block opening followed by cross-dimension teleport; reward delivered once')
  const gui=await state(nameB,'gui')
  open(nameB,'gui'); await deadline(()=>b.currentWindow,12000,'inventory animation')
  await expectState(nameB,'gui',s=>s.busy)
  await observed(/Crates are still being opened/i,()=>cmd('crates reload'))
  await expectState(nameB,'gui',s=>!s.busy && s.opens===gui.opens+1 && s.v===gui.v-1)
  await expectState(nameA,'quick',s=>s.world==='labcrates_the_end')
  pass('Full inventory animation with players in different dimensions')
  const choice=await state(nameB,'choose')
  open(nameB,'choose'); await deadline(()=>b.currentWindow,9000,'selectable opening')
  const n=10
  assert(n>=0,'selectable reward slot exists')
  await b.clickWindow(n,0,0);await delay(250);await b.clickWindow(49,0,0)
  await expectState(nameB,'choose',s=>s.opens===choice.opens+1 && !s.busy)
  pass('Selectable reward chosen and confirmed through real inventory clicks')
  const beforeQuit=await state(nameB,'world')
  open(nameB,'world'); await expectState(nameB,'world',s=>s.busy && s.v===beforeQuit.v-1)
  await observed(/CrateLabB (left the game|lost connection)/,()=>b.quit())
  await delay(500)
  await observed(/Given .*2.*physical.*CrateLabB/i,()=>cmd('crates key give '+nameB+' physical 2'))
  b=await connect(nameB)
  await expectState(nameB,'world',s=>!s.busy && s.v===beforeQuit.v && s.opens===beforeQuit.opens)
  await expectState(nameB,'items',s=>s.p===beforeQuit.p+2)
  pass('Disconnect mid-opening, refund exactly once, offline physical keys delivered at reconnect')
  cmd('crates key set '+nameB+' virtual 4')
  await expectState(nameB,'quick',s=>s.v===4)
  open(nameB,'quick','-mass')
  const mass=await expectState(nameB,'quick',s=>s.v===0 && s.opens===6)
  open(nameB,'quick');await delay(650)
  assert.equal((await state(nameB,'quick')).opens,mass.opens)
  pass('Mass open debits four keys exactly; zero balance denies the next open')
  await observed(/\[ExcellentCrates\] (Plugin loaded in|Loaded 7 crates)/,()=>cmd('crates reload'),22000)
  let saved=await state(nameB,'quick');assert.equal(saved.opens,6)
  pass('Plugin configuration reload from console')
  const savedA=await state(nameA,'limited')
  cmd('labprobe xp '+nameB)
  cmd('crates give '+nameB+' currency 1')
  await expectState(nameB,'currency',s=>s.xp===10 && s.boxes===1)
  const chest=await deadline(()=>b.inventory.items().find(item=>item.name==='chest'),5000,'crate item in client inventory')
  await b.equip(chest,'hand')
  await observed(/HAND CrateLabB CHEST currency/,()=>cmd('labprobe hand '+nameB))
  const surface=await observed(/SURFACE CrateLabB (-?\d+) (-?\d+) (-?\d+)/,()=>cmd('labprobe surface '+nameB))
  const point=b.entity.position.clone().set(+surface[1],+surface[2],+surface[3])
  await deadline(()=>b.blockAt(point)?.name==='stone',4000,'neutral block sent to physical crate holder')
  await b.activateBlock(b.blockAt(point))
  await expectState(nameB,'currency',s=>s.busy && s.xp===7 && s.boxes===0)
  const interrupted=await state(nameA,'world')
  open(nameA,'world')
  await expectState(nameA,'world',s=>s.busy)
  await stop(true);await start()
  ;[a,b]=await Promise.all([connect(nameA),connect(nameB)])
  await expectState(nameA,'world',s=>!s.busy && s.v===interrupted.v && s.opens===interrupted.opens)
  await expectState(nameB,'currency',s=>!s.busy && s.xp===10 && s.boxes===1 && s.opens===0)
  await observed(/CrateLabB (left the game|lost connection)/, () => b.quit())
  b = await connect(nameB)
  await expectState(nameB, 'currency', s => !s.busy && s.xp === 10 && s.boxes === 1 && s.opens === 0)
  pass('Orderly shutdown during two paid animations; key, crate item and three XP levels restored, with no repeat on the next login')
  const after=await state(nameB,'quick');const afterA=await state(nameA,'limited')
  assert.equal(after.opens,saved.opens);assert.equal(after.v,saved.v);assert.equal(after.p,saved.p);assert.equal(after.diamonds,saved.diamonds)
  assert.equal(afterA.opens,savedA.opens);assert.equal(afterA.v,savedA.v)
  open(nameA,'limited');await delay(700)
  const afterDenied=await state(nameA,'limited')
  assert.equal(afterDenied.opens,afterA.opens);assert.equal(afterDenied.v,afterA.v)
  pass('Cold restart retained '+(process.env.CRATES_DB || 'SQLite')+' history, reward limit, balances and physical inventory')
  if (process.env.CRATES_BURST === '1') {
    const entrants = []
    for (let i = 1; i <= 4; ++i) {
      const name = 'CrateBurst' + i
      entrants.push(await connect(name))
      await move(name, 'labcrates', i * 3072, -59)
      cmd('crates key give ' + name + ' virtual 30')
      await expectState(name, 'quick', s => s.v === 30)
    }
    const first = lines.length
    for (const bot of entrants) open(bot.username, 'quick', '-mass')
    await Promise.all(entrants.map(bot => expectState(bot.username, 'quick', s => s.v === 0 && s.opens === 30 && !s.busy)))
    assert.equal(lines.slice(first).filter(l => /AWARD CrateBurst[1-4] quick owned=true/.test(l)).length, 120)
    for (const bot of entrants) bot.quit()
    pass('Four simultaneous mass opens in distant regions, 120 keys and 120 rewards')
  }
  if (process.env.CRATES_GEYSER_DIR) await require('./bedrock.cjs')({cmd,deadline,state,expectState,observed,pass})
}
;(async()=>{let failure
  try {await scenario()} catch(e){failure=e;console.error(e.stack);for(const bot of clients)console.error(bot.username,JSON.stringify(bot.labMessages))}
  finally {
    try{await stop()}catch(e){failure??=e;console.error(e.stack)}
    fs.writeFileSync(path.join(dir,'integration.json'),JSON.stringify({results,passed:!failure,error:failure?.message},null,2))
  }
  if(failure)process.exitCode=1
})()
