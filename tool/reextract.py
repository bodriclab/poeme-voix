
import json, re, html, sys
sys.path.insert(0, '/workspace/poeme-voix/tool')
import fetch_poems as f

def text_of(frag):
    frag = re.sub(r'<sup[^>]*class="reference"[^>]*>.*?</sup>', '', frag, flags=re.S)
    frag = re.sub(r'<style.*?</style>', '', frag, flags=re.S)
    frag = re.sub(r'[\r\n]+', ' ', frag)          # les retours à la ligne du HTML ne comptent pas
    frag = re.sub(r'<br\s*/?>', '\n', frag)
    frag = re.sub(r'</p>\s*', '\n', frag)
    frag = re.sub(r'<[^>]+>', '', frag)
    t = html.unescape(frag).replace('\u00a0', ' ').replace('\ufeff', '')
    lines = [re.sub(r'[ \t]+', ' ', l).strip() for l in t.split('\n')]
    out = []
    for l in lines:
        if l == '' and (not out or out[-1] == ''): continue
        out.append(l)
    while out and out[-1] == '': out.pop()
    while out and out[0] == '': out.pop(0)
    return out

def blocks(h):
    res = []
    for m in re.finditer(r'<div[^>]*class="poem[" ][^>]*>', h):
        start = m.end(); depth = 1
        for t in re.finditer(r'<div\b|</div>', h[start:]):
            depth += 1 if t.group(0).startswith('<div') else -1
            if depth == 0:
                res.append(h[start:start + t.start()]); break
    return res

poems = []
# Les Djinns : on saute l'épigraphe de Dante et sa traduction (premiers blocs)
h = open('/workspace/poeme-voix/src/djinns.html').read()
bl = blocks(h)
texts = [text_of(b) for b in bl]
for i, t in enumerate(texts):
    print(i, t[:2])

print('---- others')
for title, author, page in [("Demain, dès l’aube","Victor Hugo","Les Contemplations/« Demain, dès l’aube, à l’heure où blanchit la campagne »"),("Chanson d’automne","Paul Verlaine","Poèmes saturniens (1902)/Chanson d’automne"),("L’Albatros","Charles Baudelaire","Les Fleurs du mal (1861)/L’Albatros"),("Le Pont Mirabeau","Guillaume Apollinaire","Alcools/Le Pont Mirabeau")]:
    hh = f.get(page)
    bs = [text_of(b) for b in blocks(hh)]
    print(title, [len([l for l in b if l]) for b in bs])
