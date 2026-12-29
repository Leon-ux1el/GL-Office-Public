from docx import Document
from docx.shared import Inches,Pt,RGBColor
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from PIL import Image,ImageDraw
from pathlib import Path
p=Path(__file__).resolve().parent/'fixtures';p.mkdir(exist_ok=True)
im=Image.new('RGB',(480,180),'#0d1624'); dr=ImageDraw.Draw(im);dr.rectangle((12,12,467,167),outline='#368ff5',width=5);dr.text((30,60),'GL OFFICE / DOCX',fill='white');im.save(p/'fixture.png')
d=Document();d.sections[0].header.paragraphs[0].text='GL OFFICE — верхний колонтитул';d.sections[0].footer.paragraphs[0].text='Контрольная копия • GANS + LEON'
fld=OxmlElement('w:fldSimple');fld.set(qn('w:instr'),'PAGE');d.sections[0].footer.paragraphs[0]._p.append(fld)
fld=OxmlElement('w:fldSimple');fld.set(qn('w:instr'),'NUMPAGES');d.sections[0].footer.paragraphs[0]._p.append(fld)
d.add_heading('Документ с таблицами',0);d.add_paragraph('Оформление DOCX: ',style='Normal');r=d.paragraphs[-1].add_run('жирный синий текст');r.bold=True;r.font.color.rgb=RGBColor.from_string('2366CA');r.font.size=Pt(14)
d.add_paragraph('Заголовок по стилю',style='Heading 1');d.add_paragraph('Элемент списка',style='List Bullet');d.add_paragraph('Второй пункт',style='List Number')
t=d.add_table(rows=5,cols=4);t.style='Table Grid'
for i,row in enumerate(t.rows):
 for j,c in enumerate(row.cells):c.text=f'Ячейка {i+1}:{j+1}'
t.cell(0,0).merge(t.cell(0,3)).text='Объединённый заголовок';t.cell(1,0).merge(t.cell(2,0)).text='Объединение по вертикали'
sh=OxmlElement('w:shd');sh.set(qn('w:fill'),'DBEAFE');t.cell(0,0)._tc.get_or_add_tcPr().append(sh)
t.cell(3,2).add_table(rows=2,cols=2).cell(0,0).text='Вложенная таблица'
d.add_picture(str(p/'fixture.png'),width=Inches(4));d.add_paragraph('Текст до явного разрыва страницы');d.add_page_break();d.add_heading('После разрыва',1);d.add_paragraph('Длинный абзац сохраняет все слова: '+'Проверяем переносы и оформление. '*400)
t=d.add_table(rows=1,cols=3);t.style='Table Grid'
for j,c in enumerate(t.rows[0].cells):c.text=['№','Описание','Статус'][j]
h=OxmlElement('w:tblHeader');t.rows[0]._tr.get_or_add_trPr().append(h)
for i in range(90):
 for j,c in enumerate(t.add_row().cells):c.text=[str(i+1),f'Строка таблицы {i+1} — перенос на следующий лист','Готово'][j]
d.save(p/'complex.docx')
d=Document();d.add_paragraph('<script>window.HACKED=true</script> & кавычки " < >');d.save(p/'escaping.docx')
d=Document();s=d.sections[0];s.page_width,s.page_height=s.page_height,s.page_width;d.add_heading('Альбомный документ',1);d.add_paragraph('Проверка ориентации');d.save(p/'landscape.docx')
