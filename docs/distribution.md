# 配布と更新

アプリ（Windows のデスクトップと Android）と拡張（Chrome と Firefox）を配る仕組みと、配ったものを更新する仕組み。
配布物は GitHub Actions が組み、GitHub Releases に公開する。リリースの手順は `.claude/skills/release/SKILL.md` にある。

## 配るもの

| 配るもの | ファイル | 作るワークフロー |
|---|---|---|
| Windows のインストーラ | `cloudmarks-setup.exe` | `.github/workflows/release.yml` |
| Android の APK | `cloudmarks.apk` | `.github/workflows/release.yml` |
| Chrome の拡張 | インストーラが入れるフォルダ（`<インストール先>\extension\chrome`） | `.github/workflows/release.yml`（インストーラに入れる） |
| Firefox の拡張 | AMO で署名した `.xpi` | `.github/workflows/release.yml`（拡張を署名するリリースだけ） |

- インストーラは、デスクトップのアプリ、Native Messaging のホスト、Chrome の拡張のフォルダ、Firefox の `.xpi` を入れる（下の「インストーラ」）。
  `<インストール先>` は `%LOCALAPPDATA%\Programs\CloudMarks`
- Chrome の拡張は、タグのコミットから作った配布版（`apps/extension/dist/chrome`）。リリースには単独で置かない。Chrome ウェブストアには出さない
- Firefox の拡張は、AMO の自分で配る拡張（unlisted）として署名をもらう。AMO のストアのページは作らない。インストーラには、
  拡張を署名するリリースではそのリリースで署名した `.xpi` を、署名しないリリースでは `extension-latest` のリリースの `.xpi` を入れる

## 置き場所

GitHub のリポジトリ `xia-sava/cloud-marks-multiplatform` のリリースに置く。ファイルの URL は
`https://github.com/xia-sava/cloud-marks-multiplatform/releases/download/<タグ>/<ファイルの名前>`。

| リリースのタグ | 置くファイル | 使いみち |
|---|---|---|
| `vX.Y.Z` | `cloudmarks-setup.exe`、`cloudmarks.apk`。拡張を署名するリリースでは `cloudmarks-firefox-X.Y.Z.xpi` も | どのバージョンで何を配ったかの記録。Firefox の更新（`updates.json` の `update_link` が指す）。GitHub の「Latest」はこのリリースに付ける |
| `latest` | `cloudmarks-setup.exe`、`cloudmarks.apk`、`latest.json`、`latest.json.sig` | アプリの更新。README のインストールの案内 |
| `extension-latest` | `cloudmarks-firefox.xpi`、`updates.json` | Firefox の更新（`update_url`）。拡張を署名しないリリースで、`release.yml` がインストーラに入れる `.xpi` |
| `extension-v0.1.0`〜`extension-v0.2.1` | `cloudmarks-firefox-X.Y.Z.xpi` | 0.2.1 までの Firefox の拡張。`extension-latest` の `updates.json` がこれを指しているあいだは消さない |

- `vX.Y.Z` はバージョンごとのリリースで、リリースのたびに新しく作る。`extension-v0.1.0`〜`extension-v0.2.1` もバージョンごとの
  リリースだが、新しくは作らない。`latest` と `extension-latest` は固定のリリースで、中のファイルだけを置き換える。`latest` は
  リリースのたびに、`extension-latest` は拡張を署名するリリースのたびに置き換える。固定のリリースは prerelease にし、「Latest」を付けない
- 固定のリリースのファイルは、配布物を先に、更新情報（`latest.json`・`latest.json.sig`・`updates.json`）を最後に置き換える。
  更新情報が、まだ置いていない配布物を指すあいだを作らないため
- タグ `latest` と `extension-latest` は、最初にリリースを作ったときのコミット（その時点の既定のブランチの先頭）を指したまま動かさない。
  `GITHUB_TOKEN` は、動かす前と後のコミットのあいだに `.github/workflows` の変更があると、タグを動かせない（403 になる）ため。
  アプリと Firefox は、タグの指すコミットではなくリリースに置いたファイルを読むので、配る中身はタグの指す先によらず替えられる
- リポジトリの設定で immutable releases（公開したリリースを変えられなくする設定）を有効にしない。固定のリリースのファイルを
  置き換えられなくなる

## 配ったら変えられないもの

配ったアプリと拡張は、次の値を前提に動く。変えると、それより前に配ったものが更新を受け取れなくなるか、ホストとやり取りできなくなる。

- **固定のリリースのタグと URL。** リポジトリの名前（`UpdateChecker.kt` と `firefox-release.ts` の `RELEASE_REPOSITORY`）、
  タグ `latest`・`extension-latest`、`releases/download/<タグ>/<ファイルの名前>` の形。アプリは、更新情報と配布物の URL をこの形で自分で組む
- **ファイルの名前。** `latest.json`、`latest.json.sig`、`cloudmarks-setup.exe`、`cloudmarks.apk`、`updates.json`
- **更新情報の公開鍵。** `UpdateInfoSignature.kt` の `UPDATE_INFO_PUBLIC_KEY`。替えると、前の鍵を持つアプリが署名を確かめられなくなる
- **更新情報と署名の形式**（下の「更新情報と署名」）
- **プラットフォームの項目の形。** アプリは、更新情報の自分の項目（`desktop` か `android`）だけを読む。別の項目を足してもよいが、
  `desktop` と `android` の欄の名前と型は変えない
- **Firefox の `update_url` と gecko の ID**（`cloud-marks-multiplatform@sava.to`）。入れた Firefox の拡張は、`update_url` から
  gecko の ID の項目を読み続ける
- **Chrome の拡張の `key`**（`contracts/native-messaging/identities.json`）。拡張の ID は `key` から決まり、ホストはこの ID の拡張だけを受け付ける
- **Native Messaging のホストの名前**（`to.sava.cloudmarksmultiplatform`）。Firefox の拡張はアプリと別に更新されるので、
  新しい拡張も古い拡張も、同じ名前でホストを呼ぶ
- **呼び出しの URL のホスト**（`identities.json` の `callUrlHost`）。配布版は `cmm.invalid`。アプリはこのホストの URL でブラウザを起動し、
  拡張はこのホストの URL を開いたタブだけを見つける（`docs/native-messaging.md` の「アプリからのコマンド（ブラウザで開く）」）。
  Firefox の拡張とアプリは別に更新されるので、新旧のどちらも同じホストを使う
- **インストーラの `AppId`、exe の名前（`CloudMarks.exe`）、インストール先（`%LOCALAPPDATA%\Programs\CloudMarks`）。** `AppId` を変えると、
  新しいインストーラが別のアプリとして並べて入る。更新を適用するスクリプトは、動いていたアプリの exe を同じパスで起動し直す。
  ホストは、拡張からアプリを開くよう求められると、自分と同じ場所の `CloudMarks.exe` を起動する（`docs/native-messaging.md` の「アプリを開く」）。
  Chrome はインストール先のフォルダから拡張を読み込み、レジストリはインストール先のパスでホストを登録する JSON を指す
- **デスクトップのアプリのデータを置くディレクトリ**（`%LOCALAPPDATA%\CloudMarks`）。更新したアプリとホストが、前の設定と認証情報を読む
- **Android のアプリケーションの ID（`to.sava.cloudmarksmultiplatform`）と署名の鍵。** 端末は、同じ ID で同じ鍵の APK でなければ
  上書きの更新を断る。`release.yml` は、APK に署名した証明書の SHA-256 を期待値と比べる

## 更新情報と署名

アプリは、固定のリリース `latest` の更新情報（`latest.json`）と署名（`latest.json.sig`）を読んで、新しいバージョンがあるかを確かめる。
`release.yml` の `update-info` ジョブが、配布物から更新情報を書き（`.github/scripts/write-update-info.sh`）、署名する。
読み手は `apps/cm/shared` の `update/`（`UpdateChecker.kt`・`UpdateInfo.kt`・`UpdateInfoSignature.kt`）。

### 更新情報（`latest.json`）

```json
{"desktop":{"versionCode":58,"versionName":"1.2.3","sha256":"<小文字の 16 進で 64 文字>"},"android":{"versionCode":58,"versionName":"1.2.3","sha256":"<小文字の 16 進で 64 文字>"}}
```

| 欄 | 型 | 内容 |
|---|---|---|
| `desktop` | オブジェクト | デスクトップの項目 |
| `android` | オブジェクト | Android の項目 |
| `<項目>.versionCode` | 整数 | 配布しているバージョンの、新旧の比較に使う数。1 以上（下の「バージョン」） |
| `<項目>.versionName` | 文字列 | 配布しているバージョンの名前。画面に出す。空白だけではいけない |
| `<項目>.sha256` | 文字列 | 配布物の SHA-256。小文字の 16 進で 64 文字 |

- BOM の無い UTF-8 の JSON のオブジェクト
- 読み手は、署名を確かめてから更新情報を読む（下の「署名」）
- 読み手は、自分のプラットフォームの項目だけを読む。ほかのキーは、形が合わなくても読まない。自分の項目が無いか `null` なら、
  読めなかったものとして扱う
- 読み手は、知らない欄を無視する。項目の中の知らない欄も同じ
- `versionCode` は JSON の整数の字句で書く。読み手は、文字列にした数、小数、指数の形を読まない。`sha256` の大文字も読まない
- 配布物の URL は載せない。アプリは、固定のリリース `latest` の配布物の名前（`cloudmarks-setup.exe`・`cloudmarks.apk`）から URL を組む。
  更新情報が決められるのは、バージョンと SHA-256 だけ
- アプリは、自分の項目の `versionCode` が動いているアプリの `versionCode` より大きければ、新しいバージョンがあると伝える

### 署名（`latest.json.sig`）

- 受け取った `latest.json` のバイト列そのものへの、`SHA256withECDSA`（ECDSA P-256）の署名。DER の署名を base64 にしたテキスト
- 書き手は、改行を入れない 1 行で書く（`base64 -w0`）。読み手は、空白と改行をすべて除いてから読む
- 公開鍵は、X.509 SubjectPublicKeyInfo の DER を base64 にしたもの。アプリのソースの `UPDATE_INFO_PUBLIC_KEY` にだけ書き、
  ワークフローはそこから読む（`.github/scripts/update-info-public-key.sh`）
- 署名が無い、読めない、合わないときは、更新情報を読まない。整形し直すなどしてバイト列が変わると、署名は合わなくなる

### 大きさの上限

| 受け取るもの | 上限 | 定数 |
|---|---|---|
| 更新情報と署名 | それぞれ 64 KiB | `ReleaseDownload.kt` の `MAX_UPDATE_INFO_BYTES` |
| 配布物（インストーラと APK） | 200 MiB | `ReleaseDownload.kt` の `MAX_RELEASE_BYTES` |

- アプリは、応答の大きさ（Content-Length）が上限を超えていれば読まない。受け取った量が上限を超えたところでも、止めて失敗にする
- `write-update-info.sh` は、上限より大きい配布物があれば、更新情報を書かずに止まる。配っても、アプリが受け取れないため
- 画面には、ダウンロードの途中で止める操作は無い

## バージョン

- **`versionName`** は、タグ名から先頭の `v` を除いたもの。`MAJOR.MINOR.PATCH` の形でなければ、`release.yml` が止まる
  （接尾辞の付いたタグも断る）
- **`versionCode`** は、`apps/cm` と `apps/extension` に触れたコミットの数（`git rev-list --count HEAD -- apps/cm apps/extension`）。
  デスクトップと Android で同じ値を使い、人は決めない。拡張だけを直したバージョンも出せるよう、拡張のコミットも数える
- ワークフローや `contracts/` だけを直したコミットでは、`versionCode` は増えない。前のリリースのあとにそうしたコミットしか無ければ、
  次のリリースは止まる
- `release.yml` は、公開の前に、`versionCode` が配布中の `latest.json` のものより増えていることを確かめ、増えていなければ止まる。
  配布中の更新情報が無ければ（404）、最初のリリースとして進む
- 同じコミットにタグを打ち直しても `versionCode` は変わらない。そのコミットの `latest.json` を公開したあとなら、止まる。
  配ったものを直すときは、直したコミットで新しいバージョンを出す。
  Android は `versionCode` が下がる上書きを断り、アプリは自分より大きい `versionCode` しか案内しないので、配ったバージョンを下げる手段は無い
- 拡張のバージョンは、`apps/extension/package.json` の `version`。いつ何にそろえるかは、下の「リリースの手順」。
  AMO は同じバージョンに 2 度署名しないので、署名に出したバージョンは使い直せない
- Firefox の拡張が求める Firefox の最小のバージョンは 142.0（manifest の `strict_min_version`）。`updates.json` の項目は
  `strict_min_version` を持たない。最小のバージョンを上げるときは、`updates.json` の項目にも足す。足さないと、新しい最小のバージョンより
  古い Firefox にも、新しいバージョンが案内される

## インストーラ

Inno Setup で組む（`apps/cm/desktopApp/installer/cloudmarks.iss`）。入れるファイルは `:desktopApp:stageInstallerFiles` が揃える
（`apps/cm/README.md` の「配布物のビルド」）。

- 管理者権限は要らない。インストール先は `%LOCALAPPDATA%\Programs\CloudMarks` で、利用者に選ばせない。スタートメニューに
  「Cloud Marks」を作る
- **インストーラは人手なしで完走する。** アプリの更新は、インストーラを `/VERYSILENT /SUPPRESSMSGBOXES /NORESTART` で走らせる。
  インストーラに画面や確認を足すときも、この引数で誰も答えずに終わるようにする。そのため、管理者権限を求めない。終わりにアプリを
  起動するかは、人が操作したときだけ尋ねる
- Native Messaging のホストを Chrome と Firefox に登録する（`docs/native-messaging.md` の「ホストの登録」）。アンインストールで登録を消す
- 更新のインストールは、`app`・`runtime`・`extension` のフォルダを消してから入れ直す。前のバージョンにあって新しいバージョンに無いファイルを
  残さないため
- インストール先の直下に、リポジトリのライセンス（`LICENSE`）と第三者のライブラリの表記（`THIRD-PARTY-NOTICES.md`）を入れる。
  JetBrains Runtime のライセンスと表記は `runtime\legal` に入る
- アンインストールが消すのは、インストール先のファイルとホストの登録だけ。アプリのデータを置くディレクトリ（`%LOCALAPPDATA%\CloudMarks`）の
  設定、認証情報、キャッシュ、ログは残る
- アンインストールすると、Chrome が拡張を読み込んでいたフォルダ（`<インストール先>\extension\chrome`）も消える。Chrome の拡張は、
  利用者が Chrome の拡張の画面で外す
- インストーラにはコードの署名をしていない。Windows の SmartScreen が警告を出す

## 第三者のライブラリの表記

`THIRD-PARTY-NOTICES.md` に、デスクトップのアプリと Android のアプリに入る第三者のライブラリ（名前、ライセンス、著作権者、URL）と、
Apache License 2.0 の NOTICE の中身と、ライセンスの本文を置く。アイコンの出典（Flaticon のアイコン、CC BY 3.0）も置く。

- インストーラはインストール先の直下に、APK は assets の直下（`assets/LICENSE`・`assets/THIRD-PARTY-NOTICES.md`）に、拡張は
  4 つの出力（配布版と開発版の Chrome と Firefox）の直下に、`LICENSE` と `THIRD-PARTY-NOTICES.md` を入れる。インストーラの分は
  `:desktopApp:stageInstallerFiles`、APK の分は `:androidApp` の `copyLicenseAssets`、拡張の分は `apps/extension/scripts/build-extension.ts`
  がコピーする。どれも、ファイルが無ければビルドが止まる。アプリと拡張の画面には出さない
- 拡張のビルドが `apps/extension` の外から読むのは、この 2 つのファイルだけ。`release.yml` が AMO に添えるソースの zip にも入れる
- 対象は、`apps/cm` の `:desktopApp` の `runtimeClasspath` と、`:androidApp` の `releaseRuntimeClasspath`。依存を足したとき、
  バージョンを上げたときは、表記も直す
- Skiko の中の Skia とそのライブラリは、Skiko のバージョンが使う Skia の `DEPS` でバージョンを確かめる。Skiko を上げたときは、表と本文も見直す
- 拡張は第三者のパッケージを入れない（esbuild がまとめるのは `apps/extension/src` だけ）。拡張のコードが npm のパッケージを読むようにしたら、
  表記に足す
- アイコン（`assets/icon/`）は、Windows のアプリ、Android のアプリ、拡張のすべてに入る。CC BY 3.0 は、配るものに作者、出典、ライセンスの URL、
  変えたことを示すよう求める

## アプリの更新

設定の画面の「アプリの更新」の節で、利用者が「更新を確認」を押したときだけ確かめる。起動したときには確かめない。

- 更新をダウンロードしてインストールできるのは、配布版だけ。開発版（デスクトップの `:desktopApp:run` など、Android のデバッグビルド）では、
  確認はできるが、ダウンロードとインストールのボタンを押せない
- 更新情報と配布物は https でだけ取る

### デスクトップ

1. 「ダウンロード」で、配布物を `%LOCALAPPDATA%\CloudMarks\updates` の下のダウンロードごとのフォルダに受け取り、SHA-256 を更新情報と比べる
2. 「今すぐインストール」で、SHA-256 をもう一度比べてから、更新を適用する PowerShell のスクリプトに渡し、アプリを終了する。
   保存先への書き込みの最中は押せない
3. スクリプトは、アプリ（JVM とランチャー）の終了を待ってから、インストーラを人手なしで走らせる。結果を
   `%LOCALAPPDATA%\CloudMarks\logs\update-apply.log` に書き足し、成功したらアプリを起動し直す
4. 適用できなかったときは、次に起動したときに、メインの画面の帯で知らせる

- 古いダウンロードのフォルダは、起動したときと、更新を確認したときに消す

### Android

1. 「ダウンロード」で、APK をアプリのキャッシュの `updates` に受け取り、SHA-256 とパッケージ名を確かめる
2. 確かめたら、端末のインストーラに渡す。インストールするかは、利用者が端末のインストーラの画面で決める。初めてのときは、
   Cloud Marks からのインストールを許可するか（「この提供元のアプリを許可」）を、端末が利用者に尋ねる
3. 端末は、同じ署名の鍵の APK でなければ上書きの更新を断る

## 拡張の更新

### Chrome

- Chrome の拡張は、インストーラが入れたフォルダ（`<インストール先>\extension\chrome`）を、デベロッパーモードで読み込んで使う。
  拡張の ID は manifest の `key` で決まる
- アプリの更新でインストーラが入れ直すと、フォルダの中のファイルは新しいバージョンに替わる。ただし、Chrome を起動し直すか、
  拡張の画面で読み込み直すまで、Chrome は新しい manifest を読まないことがある。権限を足したバージョンを出すときは、拡張の画面で
  読み込み直すよう利用者に案内する

### Firefox

- 配布版の Firefox の拡張は、manifest の `update_url`
  （`https://github.com/xia-sava/cloud-marks-multiplatform/releases/download/extension-latest/updates.json`）から更新情報を読み、
  Firefox が自分で更新する。開発版の拡張は `update_url` を持たない
- `updates.json` は、gecko の ID ごとに、最新のバージョンの項目を 1 つだけ持つ。項目の `update_link` は、そのバージョンの `.xpi` を
  置いたバージョンごとのリリースの `.xpi`、`update_hash` はその SHA-256（`sha256:` に小文字の 16 進を続けたもの）。
  `release.yml` が書く `update_link` は `vX.Y.Z` のリリースを指す。0.2.1 までのバージョンの `.xpi` は `extension-vX.Y.Z` のリリースにある
  （上の「置き場所」）。書くのは `apps/extension/scripts/firefox-updates.ts`
- Firefox の拡張は、アプリと同じタグで出すが、アプリと別に更新される。Firefox の拡張は Firefox が自分で更新し、アプリは利用者が
  設定の画面から更新するので、新しい拡張と古いホスト、古い拡張と新しいホストが組み合わさる。Native Messaging の
  メッセージの互換は、`docs/native-messaging.md` の決まりに従う。ホストは表に無い欄を無視し、知らない `protocol` には `invalidRequest` を返す。
  拡張は知らない `code` を受けても `message` を出す
- 古いホストは、知らない種類（`type`）のメッセージも `invalidRequest` で断る。拡張は、`openApp` を古いホストに断られたらアプリの更新を促し、
  `listFolders` を断られたらフォルダの一覧を読み込めなかったものとして扱う（`docs/native-messaging.md` の「拡張の振る舞い」）

## リリースの手順

アプリと拡張は、1 本のタグ `vX.Y.Z` で `release.yml` がまとめてリリースする。バージョンはアプリと拡張を合わせた全体のバージョンで、
拡張だけを直したときも、新しいバージョンのタグを打って出す。

| タグ | ワークフロー | 公開するもの |
|---|---|---|
| `vX.Y.Z` | `release.yml` | インストーラと APK と更新情報（`vX.Y.Z` と `latest` のリリース）。拡張を署名するリリースでは、Firefox の拡張も（`vX.Y.Z` と `extension-latest` のリリース） |

1. `apps/extension` を変えたら、`apps/extension/package.json` の `version` を、これから打つタグのバージョン（`X.Y.Z`）にするコミットを作る。
   そのリリースは、拡張を署名するリリースになる。拡張を変えていなければ、`version` は前のままにする。そのリリースは、拡張を署名しないリリースになる
2. `vX.Y.Z` を打つ

`release.yml` は、拡張のバージョン（`package.json` の `version`）を、`extension-latest` のリリースの `.xpi` のバージョンと、
タグのバージョンと比べて、拡張を署名するリリースかを決める。

- `extension-latest` の `.xpi` と同じなら、拡張を署名しないリリース。`extension-latest` の `.xpi` をインストーラに入れる
- `extension-latest` の `.xpi` と違い、タグと同じなら、拡張を署名するリリース。AMO で署名し、署名した `.xpi` をインストーラに入れ、
  `vX.Y.Z` と `extension-latest` のリリースにも置く。AMO の承認を待つので、署名しないリリースより 30 分ほど長くかかることがある
- どちらとも違えば止まる。拡張を変えたのに `version` をタグのバージョンにそろえていないときなど
- `extension-latest` の `.xpi` を取れなければ止まる
- `extension-latest` の `.xpi` と同じかを先に見る。`extension-latest` まで公開したあとで全体を走らせ直しても、署名し直そうとはしない

公開は、`vX.Y.Z` のリリース → `extension-latest` の `cloudmarks-firefox.xpi` → `extension-latest` の `updates.json` →
`latest` のインストーラと APK → `latest` の `latest.json` と `latest.json.sig` の順に行う（`extension-latest` は拡張を署名するリリースだけ）。

- 拡張が新しいホストを必要とする変更（古いホストが知らない種類のメッセージを拡張が送るなど）も、同じタグで出す。Firefox が自分で更新した
  新しい拡張は、利用者がアプリを更新するまで古いホストとやり取りし、古いホストが断る機能は使えない（上の「拡張の更新」）。Chrome の拡張は
  インストーラがタグのコミットから作って入れるので、アプリと一緒に新しくなる
- タグは、前のリリースが終わってから打つ。同じワークフローで待てるのは 1 つだけで、待っているあいだに次が来ると、待っていた方は取り消される
- 公開するのは、公開（public）のリポジトリで、アプリと拡張が更新を問い合わせるリポジトリと同じときだけ。非公開のリポジトリでは、
  タグを打った回が止まる
- `release.yml` は、公開したあとに、アプリと同じ URL から更新情報と署名と配布物を取り直し、署名と SHA-256 を確かめる。アプリの読み手
  （`UpdateCheckerGitHubTest`）でも読めることを確かめる。拡張を署名するリリースでは、Firefox と同じ URL から `updates.json` と `.xpi` も
  取り直して確かめる

### 手動実行

- `release.yml` は、手動実行（workflow_dispatch）でも走る。インストーラと APK を組んで成果物として 3 日残すだけで、リリースには公開しない。
  非公開のリポジトリでも走る
- 手動で実行した回の `versionName` は `dev-<コミットの短い ID>`、`versionCode` はタグを打った回と同じ数え方。手動で実行した回の
  配布物を入れた端末には、同じコミットから出したリリースは届かない（`versionCode` が同じ）
- 手動で実行した回は、Firefox の拡張を署名しない。AMO は同じバージョンに 2 度署名しないので、手動で実行した回に署名すると、
  そのバージョンのリリースで署名できなくなる
- 手動で実行した回は、`extension-latest` の `.xpi` を取れないときや、そのバージョンが `package.json` と違うときも、警告を出して進む。
  取れれば `extension-latest` の `.xpi` を入れ、取れなければ Firefox の拡張を入れずに組む

## 失敗したときのやり直し

`release.yml` のジョブは、次の順に進む。

1. `version` と `check` が並んで走る
2. `sign-firefox` と `android` が、`version` と `check` を待って並んで走る。`sign-firefox` は拡張を署名するリリースでだけ走り、
   拡張を署名しないリリースと手動実行では飛ばされる
3. `desktop` が、`sign-firefox` の終わりも待って走る
4. `update-info` → `release` → `verify-published` の順に走る

失敗したジョブだけを走らせ直すのは `gh run rerun <run の ID> --failed`、全体を走らせ直すのは `gh run rerun <run の ID>`。
ジョブのあいだで渡す成果物（配布物、更新情報、リリースノート、署名した `.xpi` など）は、タグを打った回では 7 日で消える。
失敗したジョブだけを走らせ直せるのは、この 7 日のうち。

拡張を署名するリリースでは、AMO に署名に出したあとで止まると、やり直し方が変わる。AMO は同じバージョンに 2 度署名しないので、
`sign-firefox` を走らせ直すと断られる。全体を走らせ直したときも、`extension-latest` の `.xpi` がまだ前のバージョンなら、`version` が
署名するほうへ進み、同じく断られる。

- **署名に出す前に止まったとき**（拡張を署名しないリリースの `release` より前、署名するリリースの `sign-firefox` の署名のステップより前。
  テスト、ビルド、`lint:firefox` など）**：** AMO には何も出しておらず、何も公開していない。一時的な失敗なら、失敗したジョブを走らせ直す。
  直すコミットが要るなら、止まったタグを消し、直したコミットに同じバージョンのタグを打ってよい。止まったタグを残したまま新しいバージョンの
  タグを打つと、リリースノートは前の `v*` のタグから書くので、止まったタグから先のコミットだけが載る。拡張を署名するリリースを新しい
  バージョンで出し直すときは、`package.json` の `version` もそのバージョンにそろえる
- **`sign-firefox` が成功したあと、`release` より前で止まったとき**（`sign-firefox` より後のジョブの `desktop`・`update-info`。
  `sign-firefox` と並んで走る `android` もここに入る）**：** 何も公開していないが、AMO はこのバージョンに署名している。失敗したジョブだけを
  走らせ直す（全体は走らせ直さない）。7 日を過ぎて走らせ直せなければ、下の「Firefox の拡張を手で公開する」の手順で拡張を公開してから、
  全体を走らせ直す。直すコミットが要るなら、新しいバージョンで出し、`package.json` の `version` もそのバージョンにそろえて署名し直す
- **署名の承認を待つ時間を過ぎたとき**（手での審査に回ったときなど）**：** AMO に出したバージョンは残り、承認されれば AMO の管理画面から
  署名済みの `.xpi` をダウンロードできる。`desktop` 以降は走っておらず、アプリも公開していない。承認されたら、下の
  「Firefox の拡張を手で公開する」の手順で拡張を公開してから、全体を走らせ直す。走らせ直した回は、`extension-latest` の `.xpi` が
  `package.json` の `version` と同じなので署名せず、その `.xpi` をインストーラに入れて、アプリを同じ `vX.Y.Z` のリリースに公開する。
  `sign-firefox` が署名のステップより後（`.xpi` を集める、確かめる、更新情報を書く、成果物を置くところ）で止まったときも同じ。
  AMO の管理画面から `.xpi` を取り、手で公開してから全体を走らせ直す
- **AMO にバージョンを作ったあとで、ソースを送るところ（`--upload-source-code`）だけで失敗したとき：** 同じバージョンはもう AMO にあるので、
  `sign-firefox` を走らせ直しても断られる。AMO の管理画面から、そのバージョンにソースを添える。ソースは、`sign-firefox` と同じく
  タグのコミットの `apps/extension`・`contracts/native-messaging`・`LICENSE`・`THIRD-PARTY-NOTICES.md` をまとめた zip
  （`git archive --format=zip --output <zip> vX.Y.Z -- apps/extension contracts/native-messaging LICENSE THIRD-PARTY-NOTICES.md`）。
  署名が済んで、管理画面から署名済みの `.xpi` をダウンロードできるようになったら、承認の時間切れと同じく、手で公開してから全体を走らせ直す
- **`release` で止まったとき：** バージョンごとのリリースや固定のリリースのファイルの一部だけが替わり、`latest.json` が古いままのことがある。
  そのあいだ、更新しようとしたアプリは、ダウンロードしたファイルの確認に失敗する。7 日のうちなら、失敗したジョブを走らせ直す
  （同じ成果物を置き直し、確かめ直す）。7 日を過ぎていて、`latest` の `latest.json` がまだ前のバージョンなら、全体を走らせ直す
  （配布物を組み直し、更新情報も書き直す）。ただし拡張を署名するリリースでは、その前に `extension-latest` の `updates.json` が
  今回のバージョンを指していることを確かめ、指していなければ、下の「Firefox の拡張を手で公開する」の手順で拡張を公開する
  （済んでいるところは飛ばす）。`latest.json` まで替わっていれば、全体を走らせ直しても `version` で止まるので、
  直したコミットで新しいバージョンを出す
- **`verify-published` で止まったとき：** `latest.json` まで替わっている。全体を走らせ直すと、`version` の「`versionCode` が増えていない」で
  止まる。一時的な失敗なら、`verify-published` だけを走らせ直す。公開したものが壊れていれば、直したコミットで新しいバージョンを出す。
  壊れていたのが Firefox の拡張なら、`package.json` の `version` もそのバージョンにそろえて署名し直す

### Firefox の拡張を手で公開する

署名済みの `.xpi` を、`release` と同じ置き場所に同じ順番で手で載せる。`.xpi` は、AMO の管理画面からダウンロードするか、
`sign-firefox` が残した成果物 `firefox`（7 日残る）から取る。済んでいるところは飛ばしてよい。

1. タグのコミットを checkout する（`updates.json` に書くバージョンは `package.json` から読む）
2. `.xpi` の名前を `cloudmarks-firefox-X.Y.Z.xpi` にする。名前を変え忘れると、`updates.json` の `update_link` が 404 になる
3. 載せる前に、`.xpi` の manifest を見る。バージョンが `X.Y.Z`、gecko の ID が `cloud-marks-multiplatform@sava.to`、`update_url` が
   「拡張の更新」の「Firefox」の URL であることと、AMO の署名（`META-INF/mozilla.rsa`）があることを確かめる
4. `vX.Y.Z` のリリースに `.xpi` を載せる。リリースがまだ無ければ `--verify-tag --latest=false` で作る。「Latest」は、全体を走らせ直した回が
   アプリを公開するときに付ける
5. `extension-latest` のリリースに、`cloudmarks-firefox.xpi` の名前で載せる（置き換える）。説明のバージョンは `gh release edit` で今回のものに直す
6. `npm run updates-json` で書いた `updates.json` を、最後に `extension-latest` のリリースに載せる（置き換える）
7. 載せたあとに、`update_url` から `updates.json` を取り直し、今回のバージョンの項目の `update_link` の `.xpi` の SHA-256 が
   `update_hash` と合うことを確かめる
8. 元のブランチへ戻る

```sh
git checkout vX.Y.Z
work=$(mktemp -d)
cp <ダウンロードした .xpi> "$work/cloudmarks-firefox-X.Y.Z.xpi"
unzip -p "$work/cloudmarks-firefox-X.Y.Z.xpi" manifest.json |
  jq -r '.version, .browser_specific_settings.gecko.id, .browser_specific_settings.gecko.update_url'
unzip -Z1 "$work/cloudmarks-firefox-X.Y.Z.xpi" | grep -xF 'META-INF/mozilla.rsa'
gh release create vX.Y.Z "$work/cloudmarks-firefox-X.Y.Z.xpi" --verify-tag \
  --title "X.Y.Z" --notes "<リリースノート>" --latest=false
# vX.Y.Z のリリースがもうあるときは、create の代わりに次で載せる
# gh release upload vX.Y.Z "$work/cloudmarks-firefox-X.Y.Z.xpi" --clobber
cp "$work/cloudmarks-firefox-X.Y.Z.xpi" "$work/cloudmarks-firefox.xpi"
gh release upload extension-latest "$work/cloudmarks-firefox.xpi" --clobber
gh release edit extension-latest \
  --notes "Firefox の拡張の最新のバージョン（X.Y.Z）です。Firefox は、このリリースに置いた更新情報で新しいバージョンを確かめます。"
(cd apps/extension && npm ci && npm run updates-json -- "$work/cloudmarks-firefox-X.Y.Z.xpi" "$work/updates.json")
gh release upload extension-latest "$work/updates.json" --clobber
curl -fsSL -o "$work/published-updates.json" \
  https://github.com/xia-sava/cloud-marks-multiplatform/releases/download/extension-latest/updates.json
jq -r '.addons["cloud-marks-multiplatform@sava.to"].updates[] | select(.version == "X.Y.Z") | .update_link, .update_hash' \
  "$work/published-updates.json"
curl -fsSL -o "$work/published.xpi" <上で出た update_link>
echo "sha256:$(sha256sum "$work/published.xpi" | cut -d' ' -f1)"   # 上で出た update_hash と同じであること
git switch -
```

## secrets

`release.yml` は、リポジトリの secrets を読む。secrets は、それを使うステップにだけ渡す。

| 名前 | 中身 | 使うジョブ |
|---|---|---|
| `UPDATE_INFO_SIGNING_KEY` | 更新情報に署名する ECDSA P-256 の秘密鍵（PEM）。対になる公開鍵が `UPDATE_INFO_PUBLIC_KEY` | `release.yml` の `update-info` |
| `ANDROID_KEYSTORE_BASE64` | APK に署名する鍵のキーストアを base64 にしたもの | `release.yml` の `android` |
| `ANDROID_KEYSTORE_PASSWORD` | キーストアのパスワード | `release.yml` の `android` |
| `ANDROID_KEY_PASSWORD` | キーストアの中の鍵のパスワード。鍵の別名（`cloudmarks`）は秘密ではないので、ワークフローに書く | `release.yml` の `android` |
| `AMO_JWT_ISSUER` | AMO の API の鍵の発行者（JWT issuer） | `release.yml` の `sign-firefox` |
| `AMO_JWT_SECRET` | AMO の API の鍵の秘密（JWT secret） | `release.yml` の `sign-firefox` |

- secrets が無ければ、そのジョブは足りない名前を挙げて止まる。AMO の鍵は、拡張を署名するリリースでだけ読む
- 署名の鍵を持つジョブは、リリースを書き換える権限を持たない。リリースを書き換える権限（`contents: write`）を持つのは、
  `release` ジョブだけ
