from pathlib import Path
import sys

def prepare(lab):
    data = lab / 'plugins' / 'ExcellentCrates'
    for folder in ['keys', 'crates']:
        (data / folder).mkdir(exist_ok=True, parents=True)
    for key in ['virtual', 'physical']:
        (data/'keys'/f'{key}.yml').write_text(f"Name: {key}\nVirtual: {str(key=='virtual').lower()}\nItemStackable: true\n", encoding='utf-8')
    for crate, animation, key in [('quick','', 'virtual'), ('items','', 'physical'), ('world','simple_roll','virtual'), ('limited','simple_roll','virtual'), ('gui','csgo','virtual'),('choose','selective_1','virtual'),('currency','simple_roll','virtual')]:
        reward = 'ITEM' if crate=='items' else 'COMMAND'
        text = f"""_dataver: 600
Name: {crate}
Preview:
  Enabled: true
  Id: default
Animation:
  Enabled: {str(bool(animation)).lower()}
  Id: {animation or 'default'}
Key:
  Required: true
  Ids: [{key}]
Block:
  Hologram:
    Enabled: true
    Template: default
  Effect:
    Enabled: true
    Model: helix
    Particle:
      Name: cloud
Rewards:
  List:
    award:
      Name: Lab award
      Type: {reward}
      Weight: 1.0
      Rarity: common
      Commands:
        - labprobe mark %player_name%
"""
        if reward=='ITEM':
            text += """      ItemsData:
        '0':
          Provider: vanilla
          Data:
            Value: '{count:1,id:"minecraft:diamond"}'
            DataVersion: 4671
"""
        if crate=='limited': text += '      Limits:\n        Enabled: true\n        GlobalAmount: 1\n'
        if crate=='currency':
            text = text.replace('Key:\n  Required: true\n  Ids: [virtual]\n', """CostOptions:
  levels:
    Enabled: true
    Entries:
      '0':
        Type: currency
        Currency: xp_level
        Amount: 3
""")
        (data/'crates'/f'{crate}.yml').write_text(text,encoding='utf-8')
if __name__=='__main__':
    prepare(Path(sys.argv[1]).resolve())
