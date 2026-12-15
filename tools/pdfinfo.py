import sys, fitz
sys.stdout.reconfigure(encoding='utf-8')
p = sys.argv[1]; doc = fitz.open(p)
print('paginas', doc.page_count)
for i, pg in enumerate(doc):
    r = pg.rect
    imgs = pg.get_images(full=True)
    info = []
    for im in imgs:
        x = doc.extract_image(im[0])
        info.append(f"{im[2]}x{im[3]} {x['ext']} {len(x['image'])//1024}KB")
    print(f"p{i+1}: {r.width:.0f}x{r.height:.0f}pt imgs={info} texto={pg.get_text()[:120]!r}")
    if len(sys.argv) > 2:
        pg.get_pixmap(dpi=60).save(f"{sys.argv[2]}_p{i+1}.png")
