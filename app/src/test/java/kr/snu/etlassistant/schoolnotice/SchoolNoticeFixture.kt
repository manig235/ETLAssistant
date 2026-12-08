package kr.snu.etlassistant.schoolnotice

/**
 * 2026-12-08에 익명 GET으로 받은 공개 게시판 첫 쪽에서 목록 표만 줄인 것. 작성자 칸의 사람 이름은 "OOO"로, 제목 속 사람 이름은 지웠다.
 */
object SchoolNoticeFixture {
    /** https://www.snu.ac.kr/snunow/notice/genernal (제목은 span.txt, 옆에 "첨부파일 있음" 표시). */
    val SNU = """
<table>
        <caption><strong>일반공지 게시물</strong> <p>제목, 등록일을 포함하는 표</p></caption>
        <thead>
          <tr>
            <th scope="col">분류</th>
            <th scope="col">제목</th>
            <th scope="col">등록일</th>
          </tr>
        </thead>
        <tbody>
          <tr>
            <td class="col-title file">
              <a href="/snunow/notice/genernal?md=v&bbsidx=180455">
                <span class="clip"><span class="txt">개인정보 처리방침 개정 고지(2026년 12월 8일자)</span></span>
                <span class="icon-file">첨부파일 있음</span>
              </a>
            </td>
            <td class="col-date">2026. 12. 2.</td>
          </tr>
          <tr>
            <td class="col-title file">
              <a href="/snunow/notice/genernal?md=v&bbsidx=179675">
                <span class="clip"><span class="txt">2027학년도 관악학생생활관 대학원생 및 연구생 신청 선발 안내</span></span>
                <span class="icon-file">첨부파일 있음</span>
              </a>
            </td>
            <td class="col-date">2026. 11. 18.</td>
          </tr>
          <tr>
            <td class="col-title">
              <a href="/snunow/notice/genernal?md=v&bbsidx=178199">
                <span class="clip"><span class="txt">10월 29일(목)~10월 30일(금) 학사과_학사 관련 제증명 발급 중단 안내</span></span>
              </a>
            </td>
            <td class="col-date">2026. 10. 28.</td>
          </tr>
        </tbody>
      </table>
    """

    /** https://eng.snu.ac.kr/communication/notice/notice (고정 공지 + 일반 글, 제목은 a 안 글자). */
    val ENG = """
    <table class="tbl-st1">
      <thead>
        <tr class="">
          <th scope="col" class="no">No.</th>
          <th scope="col" class="label">구분</th>
          <th scope="col" class="tit">제목</th>
          <th scope="col" class="file">파일</th>
          <th scope="col" class="date">등록일</th>
          <th scope="col" class="name">작성자</th>
          <th scope="col" class="traffic">조회수</th>
        </tr>
      </thead>
      <tbody>
        <tr class="em">
          <td class="no">공지</td>
          <td class="label"> <span>장학</span></td>
          <td class="tal"><a href="/communication/notice/notice?md=v&bbsidx=8576">2027학년도 1학기 국가근로장학사업 1차 학생 신청 기간 안내</a></td>
          <td class="file">
            <span>첨부파일 존재</span>
          </td>
          <td class="date">2026.12.02.</td>
          <td class="name">학생행정실</td>
          <td class="traffic">138</td>
          </tr>
        <tr class="em">
          <td class="no">공지</td>
          <td class="label"> <span>공지</span></td>
          <td class="tal"><a href="/communication/notice/notice?md=v&bbsidx=8574">[서울대 공대 정보화지원실] 신규 GPU 플랫폼(Mondrian AI &#039;Runyour Cloud&#039;) 오프라인 사용자 교육 안내 (12/17)</a></td>
          <td class="file">
          </td>
          <td class="date">2026.12.02.</td>
          <td class="name">공대(정보화지원실)</td>
          <td class="traffic">293</td>
          </tr>
        <tr>
          <td class="no">4045</td>
          <td class="label"> <span>공지</span></td>
          <td class="tal"><a href="/communication/notice/notice?md=v&bbsidx=8589">300동 식당(구시아 푸드마켓) 연말·연초 휴무 안내</a></td>
          <td class="file">
          </td>
          <td class="date">2026.12.08.</td>
          <td class="name">OOO</td>
          <td class="traffic">4</td>
          </tr>
        <tr>
          <td class="no">4043</td>
          <td class="label"> <span>장학</span></td>
          <td class="tal"><a href="/communication/notice/notice?md=v&bbsidx=8587">2027-2028 중국 정부초청 장학생 선발 안내</a></td>
          <td class="file">
            <span>첨부파일 존재</span>
          </td>
          <td class="date">2026.12.08.</td>
          <td class="name">학생행정실</td>
          <td class="traffic">24</td>
          </tr>
      </tbody>
    </table>
    """

    /** https://aerospace.snu.ac.kr/board/notice (`bm=v`, 링크 끝에 `&page=1`). */
    val AEROSPACE = """
<tbody>
    <tr class="noti">
      <td class="noti-ico" class="TAC">공지</td>
      <td class="title noti-tit">
        <div class="bbs-category">[공통]</div>
        <a href="/board/notice?bm=v&bbsidx=31608&page=1"><span class="">2026학년도 2학기 강의평가 실시 안내(12/11(금)~12/28(월))</span></a>
        <img src="/_skin/kor/images/board/icon_new.gif" alt="새로운 게시물" />
        <img src="/_skin/kor/images/board/icon_disk.gif" alt="첨부파일이 있는 게시물" />
        <span class="block hidden-sm-up"> 2026-12-07 / 44</span>
      </td>
      <td class="hidden-xs-down">2026-12-07</td>
      <td class="hidden-sm-down">44</td>
    </tr>
    <tr>
      <td>8742</td>
      <td class="title left ">
        <div class="bbs-category">[공통]</div>
        <a href="/board/notice?bm=v&bbsidx=31609&page=1"><span class="">2027학년도 1학기 등록, 복학, 재입학 및 휴학 일정 안내</span></a>
        <span class="hidden-sm-up">2026-12-08</span>
          <img src="/_skin/kor/images/board/icon_new.gif" alt="새로운 게시물" />
          <img src="/_skin/kor/images/board/icon_disk.gif" alt="첨부파일이 있는 게시물" />
      </td>
      <td class="hidden-xs-down">2026-12-08</td>
      <td class="hidden-sm-down">15</td>
    </tr>
</tbody>
    """

    /** https://naoe.snu.ac.kr/news/notice (원자핵공학과와 같은 모양, 제목 안에 날짜가 든 글). */
    val NAOE = """
<tbody>
          <tr>
            <td class="text-center FS12">8021</td>
            <td class="text-center hidden-sm-down">공통</td>
            <td class="title left ">
              <span class="hidden-md-up">[공통]</span>
              <a href="/news/notice?md=v&bbsidx=21653"><span class="">2027 HD현대 &#039;Future Builders 채용&#039; 서울대 런치설명회 및 채용상담회 (12/10)</span></a>
              <img src="/_skin/kor/images/board/icon_new.gif" alt="새로운 게시물">
              <span class="hidden-sm-up mobile-name">OOO | 2026-12-03 | Hit 571</span>
            </td>
            <td class="text-center hidden-xs-down">OOO</td>
            <td class="text-center hidden-xs-down FS12">2026-12-03</td>
            <td class="text-center hidden-sm-down FS12">571</td>
          </tr>
          <tr>
            <td class="text-center FS12">8011</td>
            <td class="text-center hidden-sm-down">대학원</td>
            <td class="title left ">
              <span class="hidden-md-up">[대학원]</span>
              <a href="/news/notice?md=v&bbsidx=21642"><span class="">[2026-2 박사학위논문 공개발표] 2026. 12. 2.(수) 선박저항성능연구실</span></a>
              <span class="hidden-sm-up mobile-name">OOO | 2026-11-30 | Hit 128</span>
            </td>
            <td class="text-center hidden-xs-down">OOO</td>
            <td class="text-center hidden-xs-down FS12">2026-11-30</td>
            <td class="text-center hidden-sm-down FS12">128</td>
          </tr>
</tbody>
    """
}
