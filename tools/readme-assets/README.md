# README 그림 만들기

저장소 첫 화면 `README.md`의 그림(`docs/readme/`)을 만드는 도구예요.

```sh
pip install fonttools pillow
python tools/readme-assets/gen.py            # 동작·배너·배지·구분선·아이콘·4단계·소셜 미리보기 SVG
python -m unittest discover -s tools/readme-assets -p "test_*.py"   # 무게·외부 참조·경로·재현성 검사
```

- 캐릭터는 Windows 펫 뼈대(`desktop/ui/src/Robot.tsx`)와 같은 부품이고, 동작은 SVG 안 CSS 키프레임이에요. 동작 줄이기를 켠 사람에게는 대표 장면에 멈춰요.
- 그림 속 글자는 Pretendard(`app/src/main/res/font`)와 `fonts/Quicksand-Bold.ttf`(Google Fonts Quicksand를 굵기 700으로 고정, SIL OFL 1.1, `fonts/OFL.txt`)를 윤곽선으로 넣어요.
- 캐릭터나 문구를 바꾸면 `gen.py`를 고치고 다시 돌려요. 결과 SVG는 손으로 고치지 않아요(검사가 생성기 결과와 같은지 봐요).
