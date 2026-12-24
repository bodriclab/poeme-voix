import json, re, sys
sys.argv=['x']
exec(open('reextract.py').read().split("poems = []")[0])

def join_blocks(bs, merge_next=()):
    # bs: liste de blocs (listes de vers) ; merge_next: indices de blocs à coller au précédent (coupure de page)
    out = []
    for i, b in enumerate(bs):
        b = [l for l in b if l != ''] if not any(l == '' for l in b[1:-1]) else b
        if i == 0:
            out += b; continue
        if i in merge_next:
            out += b
        else:
            if out and out[-1] != '': out.append('')
            out += b
    return out

h = open('/workspace/poeme-voix/src/djinns.html').read()
bl = [text_of(b) for b in blocks(h)]
dj = join_blocks(bl[2:21], merge_next={3, 8, 13, 18})
poems = [{'id': 'djinns', 'title': 'Les Djinns', 'author': 'Victor Hugo', 'source': 'Wikisource, Les Orientales/Les Djinns', 'lines': dj}]
for pid, title, author, page in [("demain_aube","Demain, dès l’aube","Victor Hugo","Les Contemplations/« Demain, dès l’aube, à l’heure où blanchit la campagne »"),("chanson_automne","Chanson d’automne","Paul Verlaine","Poèmes saturniens (1902)/Chanson d’automne"),("albatros","L’Albatros","Charles Baudelaire","Les Fleurs du mal (1861)/L’Albatros"),("pont_mirabeau","Le Pont Mirabeau","Guillaume Apollinaire","Alcools/Le Pont Mirabeau")]:
    bs = [text_of(b) for b in blocks(f.get(page))]
    poems.append({'id': pid, 'title': title, 'author': author, 'source': 'Wikisource, ' + page, 'lines': join_blocks(bs)})
json.dump(poems, open('/workspace/poeme-voix/app/src/main/assets/poems.json', 'w'), ensure_ascii=False, indent=1)
for p in poems:
    print('=====', p['title'], len([l for l in p['lines'] if l]))
    print('\n'.join(p['lines']))
