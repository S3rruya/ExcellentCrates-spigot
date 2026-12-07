from pathlib import Path
import subprocess,sys,zipfile
lab=Path(sys.argv[1]).resolve()
project=Path(__file__).resolve().parent.parent
jdk=Path(sys.argv[2])/ 'bin'
classes=lab.parent/'probe-classes';classes.mkdir(exist_ok=True)
api=next((lab/'libraries/dev/folia/folia-api').rglob('*.jar'))
plugin=next(p for p in (project/'target').glob('ExcellentCrates-*.jar') if not p.name.endswith('-sources.jar'))
jars=[api,plugin,*sorted((lab/'plugins').glob('nightcore-*.jar')),*sorted((lab/'plugins').glob('PlaceholderAPI-*.jar')),*sorted((lab/'libraries').rglob('*.jar'))]
import os
cp=os.pathsep.join(str(p) for p in dict.fromkeys(jars))
args=lab.parent/'probe-javac.args'
def quote(v):return '"'+str(v).replace('\\','/')+'"'
args.write_text('\n'.join(['--release','21','-encoding','UTF-8','-proc:none','-d',quote(classes),'-cp',quote(cp),quote(project/'lab/CrateLabProbe.java')]),encoding='utf-8')
subprocess.run([str(jdk/'javac'),'@'+str(args)],check=True)
with zipfile.ZipFile(lab/'plugins/CrateLabProbe.jar','w',zipfile.ZIP_DEFLATED) as z:
 z.write(project/'lab/probe-plugin.yml','plugin.yml')
 for f in classes.rglob('*.class'):z.write(f,str(f.relative_to(classes)))
