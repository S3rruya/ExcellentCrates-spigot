'use strict'
const path = require('node:path')
const fs = require('node:fs')
const assert = require('node:assert/strict')
const {spawn} = require('node:child_process')
const {once} = require('node:events')
module.exports = async function checkBedrock({cmd, deadline, state, expectState, observed, pass}) {
  const bedrock = require('bedrock-protocol')
  const dir = path.resolve(process.env.CRATES_GEYSER_DIR)
  const address = fs.readFileSync(path.join(dir,'config.yml'),'utf8')
  assert.match(address, /bedrock:\s+address: 127\.0\.0\.1/)
  const port = Number(/bedrock:\s+address: 127\.0\.0\.1\s+port: (\d+)/.exec(address)[1])
  const output = fs.createWriteStream(path.join(path.dirname(dir),'geyser-test.log'))
  let ready = false, client, problem, started = false, containers = 0, contents = 0
  const proxy = spawn(process.env.CRATES_GEYSER_JAVA || 'java',
    ['-XX:ActiveProcessorCount=2','-Xms128m','-Xmx640m','-Duser.language=en','-Dterminal.jline=false','-jar','Geyser.jar','--nogui'],
    {cwd:dir,windowsHide:true,stdio:['pipe','pipe','pipe']})
  for(const stream of [proxy.stdout,proxy.stderr]) stream.on('data',chunk=>{
    output.write(chunk)
    if (/Started Geyser on|Geyser iniciado em/i.test(String(chunk))) ready=true
  })
  const name='CrateLabBed'
  try {
    await deadline(()=>{if(proxy.exitCode!==null)throw Error('Geyser exited');return ready},60000,'loopback Geyser')
    client=bedrock.createClient({host:'127.0.0.1',port,transport:'raknet',version:'1.26.60',username:name,offline:true,
      skipPing:true,raknetBackend:'raknet-native',useRaknetWorkers:false,connectTimeout:20000,conLog:()=>{}})
    client.on('error',e=>{problem=e})
    client.on('kick',e=>{problem=Error('Bedrock kick '+JSON.stringify(e))})
    client.on('start_game',()=>{started=true})
    client.on('container_open',()=>{containers++})
    client.on('inventory_content',()=>{contents++})
    await deadline(()=>{if(problem)throw problem;return started},55000,'Bedrock start_game')
    await expectState(name,'items',s=>s.p===0 && s.diamonds===0)
    cmd('op '+name)
    cmd('crates key give '+name+' physical 1')
    await expectState(name,'items',s=>s.p===1)
    const command = text=>client.queue('command_request',{command:text,origin:{type:'player',uuid:'00000000-0000-0000-0000-000000000000',request_id:'crates-lab',player_entity_id:0n},internal:false,version:'1'})
    await observed(/AWARD CrateLabBed items owned=true/,()=>command('/crates open items'),15000)
    const balance=await state(name,'items')
    assert.equal(balance.p,0);assert.equal(balance.diamonds,1);assert.equal(balance.opens,1)
    const before=contents
    command('/crates preview items')
    await deadline(()=>containers>0 && contents>before,15000,'translated Bedrock container and contents')
    pass('Bedrock 26.60 through Geyser: client command, one physical key, one diamond and inventory preview',
      {physical:balance.p,diamonds:balance.diamonds,containers})
  } finally {
    if(client)client.close()
    if(proxy.exitCode===null) {
      const ended=once(proxy,'exit');proxy.stdin.write('geyser stop\n')
      const timer=setTimeout(()=>{if(proxy.exitCode===null)proxy.kill()},12000)
      await ended;clearTimeout(timer)
    }
    output.end()
  }
}
