while read n u; do
  f=$(mktemp); c=$(curl -sL -m 15 -A "Mozilla/5.0 (Linux; Android 16) Ishara" -o $f -w "%{http_code} %{size_download} %{time_total}" "$u")
  i=$(grep -o "<item" $f | wc -l); d=$(grep -oP "<pubDate>\K[^<]+" $f | head -2 | tr '\n' ';'); t=$(python3 - $f <<'P'
import sys,re,html
s=open(sys.argv[1],encoding='utf-8',errors='replace').read()
for m in re.findall(r'<item.*?</item>',s,re.S)[:2]:
    g=lambda k:(re.search(r'<%s[^>]*>(.*?)</%s>'%(k,k),m,re.S) or [0,''])[1]
    c=lambda x:re.sub(r'\s+',' ',re.sub(r'<[^>]+>','',html.unescape(re.sub(r'<!\[CDATA\[|\]\]>','',x)))).strip()
    print('     T:',c(g('title'))[:90],'| D:',c(g('description'))[:140],'| full:',len(c(g('content:encoded'))))
P
)
  echo "FEED $n $c items=$i $d"; echo "$t"
done <<'L'
tribune-top https://publish.tribuneindia.com/newscategory/top-headlines/feed/
tribune-punjab https://publish.tribuneindia.com/state/punjab/feed/
tribune-india https://publish.tribuneindia.com/newscategory/india/feed/
tribune-world https://publish.tribuneindia.com/newscategory/world/feed/
tribune-sports https://publish.tribuneindia.com/newscategory/sports/feed/
tribune-business https://publish.tribuneindia.com/newscategory/business/feed/
tribune-bathinda https://publish.tribuneindia.com/city/bathinda/feed/
tribune-editorials https://publish.tribuneindia.com/newscategory/editorials/feed/
ptribune https://publish.punjabitribuneonline.com/feed/
ptribune2 https://publish.punjabitribuneonline.com/newscategory/punjab/feed/
ptribune3 https://www.punjabitribuneonline.com/feed/
dainik https://publish.dainiktribuneonline.com/feed/
gn-tribune https://news.google.com/rss/search?q=site:tribuneindia.com+when:1d&hl=en-IN&gl=IN&ceid=IN:en
gn-top https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en
gn-hi https://news.google.com/rss?hl=hi&gl=IN&ceid=IN:hi
gn-pa https://news.google.com/rss?hl=pa&gl=IN&ceid=IN:pa
gn-topic https://news.google.com/rss/search?q=Punjab+weather+when:2d&hl=en-IN&gl=IN&ceid=IN:en
bbc-pa https://feeds.bbci.co.uk/punjabi/rss.xml
bbc-hi https://feeds.bbci.co.uk/hindi/rss.xml
bbc-in https://feeds.bbci.co.uk/news/world/asia/india/rss.xml
ie https://indianexpress.com/feed/
ie-pb https://indianexpress.com/section/cities/chandigarh/feed/
ht https://www.hindustantimes.com/feeds/rss/india-news/rssfeed.xml
toi https://timesofindia.indiatimes.com/rssfeedstopstories.cms
hindu https://www.thehindu.com/news/national/feeder/default.rss
bhaskar https://www.bhaskar.com/rss-v1--category-1061.xml
jagran https://www.jagran.com/rss/news/national.xml
jagbani https://jagbani.punjabkesari.in/rss/punjab
L
