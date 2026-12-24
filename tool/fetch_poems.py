import json, re, html, urllib.request, urllib.parse, sys, time
UA={'User-Agent':'PoemeVoix/0.1 (test app; contact bodriclab)'}
def get(page):
    u='https://fr.wikisource.org/w/api.php?'+urllib.parse.urlencode({'action':'parse','page':page,'prop':'text','format':'json','formatversion':'2','disablelimitreport':'1'})
    return json.load(urllib.request.urlopen(urllib.request.Request(u,headers=UA)))['parse']['text']
def text_of(frag):
    frag=re.sub(r'<sup[^>]*class="reference"[^>]*>.*?</sup>','',frag,flags=re.S)
    frag=re.sub(r'<style.*?</style>','',frag,flags=re.S)
    frag=re.sub(r'<br\s*/?>','\n',frag)
    frag=re.sub(r'</p>\s*','\n',frag)
    frag=re.sub(r'<[^>]+>','',frag)
    t=html.unescape(frag).replace('\u00a0',' ').replace('\ufeff','')
    lines=[re.sub(r'[ \t]+',' ',l).strip() for l in t.split('\n')]
    out=[]
    for l in lines:
        if l=='' and (not out or out[-1]==''): continue
        out.append(l)
    while out and out[-1]=='': out.pop()
    while out and out[0]=='': out.pop(0)
    return out
def poem_lines(h):
    # content of elements with class poem
    res=[]
    for m in re.finditer(r'<div[^>]*class="poem[" ][^>]*>', h):
        start=m.end(); depth=1; i=start
        for t in re.finditer(r'<div\b|</div>', h[start:]):
            depth += 1 if t.group(0).startswith('<div') else -1
            if depth==0:
                res.append(h[start:start+t.start()]); break
    lines=[]
    for r in res:
        if lines: lines.append('')
        lines+=text_of(r)
    return lines
if __name__=='__main__':
    poems=json.loads(sys.argv[1])
    out=[]
    for title,author,page in poems:
        h=get(page)
        L=poem_lines(h)
        out.append({'title':title,'author':author,'page':page,'lines':L})
        print(title, len([l for l in L if l]),'vers', file=sys.stderr)
        time.sleep(0.5)
    json.dump(out,open(sys.argv[2],'w'),ensure_ascii=False,indent=1)
