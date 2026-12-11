package dev.knok.webtalk

/**
 * 抽出検証用の HTML fixture（T10）。
 *
 * 現実的なニュースページの構造（ヘッダー/nav・本文 article・関連記事 aside・フッター）を再現する。
 * 内容はすべてオリジナルであり、目的は以下:
 * - 著作権の回避
 * - 再現性の確保（network 不要・Eミュレで data: URL 読み込み）
 * - Readability の boilerplate（nav/aside/footer）除外検証
 *
 * 実ページでの検証（network 必要）は実機 E2E（TODOS）で行う役割分担。
 */
object Fixtures {

    /**
     * 日本語ニュース記事のようなページ。
     *
     * 本文（h1＋段落）のみが抽出され、global-nav・related aside・footer の
     * boilerplate は除外されることを検証する（semantic HTML5 構成）。
     */
    val japaneseNewsArticle: String = """
        <!DOCTYPE html>
        <html lang="ja">
        <head>
          <meta charset="utf-8">
          <title>国内研究チームが次世代蓄電池の量産化に成功 | テックサンプル</title>
        </head>
        <body>
          <header class="site-header">
            <span class="logo">テックサンプル</span>
            <nav class="global-nav">
              <a href="/">ホーム</a>
              <a href="/tech">テック</a>
              <a href="/business">ビジネス</a>
              <a href="/science">サイエンス</a>
              <a href="/sports">スポーツ</a>
              <a href="/entertainment">エンタメ</a>
            </nav>
          </header>

          <main class="content">
            <article class="article">
              <h1>国内研究チームが次世代蓄電池の量産化に成功</h1>
              <p class="lead">国内の大学研究チームは、次世代リチウムイオン蓄電池の量産化に成功したと発表した。新しい電極材料を用いることで、従来の蓄電池のおよそ2倍のエネルギー密度を実現したという。</p>
              <p>研究チームによると、シリコンと炭素の複合電極を採用することで、充電時間も従来比で半分に短縮できる。十分間で最大八十パーセントまで充電できる見込みで、実用性が大幅に高まる。</p>
              <p>同チームは今後、この技術を電気自動車向けに実用化し、2028年の量産開始を目指す。製造コストも従来より抑えられる見込みで、環境への貢献も期待される。</p>
              <p>業界関係者は今回の成果を高く評価している。航続距離の延長と充電の高速化によって、電気自動車の普及がさらに加速するとみている。</p>
              <p>研究チームは今後、耐久性と安全性に関する検証を継続し、公道での走行試験を進める予定だ。早期の実用化が見込まれる。</p>
            </article>

            <aside class="related-articles">
              <h2>関連記事</h2>
              <ul>
                <li><a href="/a1">蓄電池市場の動向を解説</a></li>
                <li><a href="/a2">電気自動車の比較レビュー</a></li>
                <li><a href="/a3">再生エネルギーの最新情報</a></li>
              </ul>
            </aside>
          </main>

          <footer class="site-footer">
            <nav class="footer-nav">
              <a href="/about">概要</a>
              <a href="/contact">お問い合わせ</a>
              <a href="/privacy">プライバシー</a>
            </nav>
            <p class="copyright">copyright (c) 2026 テックサンプル. All rights reserved.</p>
          </footer>
        </body>
        </html>
    """.trimIndent()
}
