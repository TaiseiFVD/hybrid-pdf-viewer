# Hybrid PDF Viewer for Android

[![GitHub release](https://img.shields.io/github/v/release/TaiseiFVD/hybrid-pdf-viewer?include_prereleases&label=Latest%20Release)](https://github.com/TaiseiFVD/hybrid-pdf-viewer/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

> 📥 **最新のアプリ (APK) のダウンロードは [Releases ページ](https://github.com/TaiseiFVD/hybrid-pdf-viewer/releases) から行えます。**

**Hybrid PDF Viewer** は、「漫画・書籍の読書」と「電子部品のデータシート・回路図・取扱説明書の閲覧」という2つの異なる用途を1つのアプリで高次元に両立する Android 向けハイブリッド PDF・画像ビューワーです。本アプリはAI支援（Antigravity + Gemini Argon）を活用して開発しました。

---

## 主な特徴

### 1. ファイル管理・NAS (SMB) ＆ 軽量ファイラー
- **ローカル (SAF) ＆ NAS (SMB1/SMB2/SMB3) 対応**:
  - 端末内の指定フォルダ（Storage Access Framework）に加え、`smb://192.168.x.x/share/` 形式でのネットワーク共有フォルダ（NAS / Windows共有 / Samba）の直接マウント・再帰スキャンに対応。
- **PDF ＆ 画像フォーマット対応**:
  - `.pdf` に加え、`.jpg` / `.jpeg` / `.png` / `.bmp` / `.webp` の表示・ディープズームに対応。
- **フォルダ階層グリッド＆タイトル別シリーズスタック**:
  - サブフォルダの階層ナビゲーション（パンくずリスト付き）と、ファイル名からの巻数自動認識（`第01巻`, `vol.2`, `(3)` 等）によるシリーズスタック表示、および自然順ソート（1 → 2 → 10）。
- **軽量 WebP サムネイルキャッシュ ＆ 自動ガベージコレクション**:
  - 初回スキャン時に1ページ目を軽量 WebP（300×400）として内部キャッシュし、一覧スクロール時の高速描画を実現。
  - アプリ内軽量ファイラー（ファイル／フォルダのリネーム・移動・新規フォルダ作成・削除）に加え、外部ファイラーでリネーム・移動されたファイルの**レジューム＆設定スマート引き継ぎ**と**孤立キャッシュ自動掃除（GC）**を搭載。

### 2. 漫画・書籍モード特化機能
- **見開き（2ページ並列）表示 ＆ 表紙単独オフセット**:
  - 横画面時の自動見開き表示と、1ページ目（表紙）の単独表示オフセット切り替え。
- **50:50 ページ分割 ＆ ページ連結**:
  - 見開きスキャンされたページを 50:50 で左右片方ずつ画面サイズに合わせて表示する**ページ分割**（現在ページのみ／全ページ）。
  - 単ページスキャンされた見開きイラストや図面を、1つ前のページ（または次のページ）と隙間なく1画面に結合する**ページ連結**。
- **シリーズ連続読書（巻跨ぎ遷移）**:
  - 最終ページから次の巻の1ページ目へシームレスに遷移。
- **スキャン余白の自動／手動トリミング（Margin Crop）**。

### 3. データシート・回路図・取説モード特化機能
- **ディープズーム（タイルドレンダリング）**:
  - ピンチイン拡大時に画面表示領域（Viewport）のみを高解像度で再レンダリングし、OOM（メモリ不足）を防ぎながら回路図の極小文字や配線を鮮明に描画。
- **ページ単位／全ページの 90度回転トグル**:
  - 横向きの回路図ページのみをワンタップで90度回転し、ファイルごとの表示プロファイルに自動保存。
- **目次（Outline / しおり）ツリー ＆ インクリメンタルテキスト検索（ハイライト表示）**。
- **リファレンス用ピン留め（フローティング小窓 ／ スプリットビュー 2画面分割）**:
  - ピン配置図やブロック図のページを固定表示したまま、別ページの解説やレジスタ表を並行閲覧可能。

---

## 動作要件・技術スタック

- **対応 OS**: Android 12.0 (API Level 31) 以上（Target / Compile SDK: 35）
- **言語 / UI**: Kotlin 2.1 / Jetpack Compose (Material 3)
- **アーキテクチャ**: MVVM + Repository (Room SQLite, Kotlin Coroutines / Flow, Navigation Compose)
- **PDF / 画像エンジン**: Android `PdfRenderer` (API 35 PDFium Extensions 対応) + `BitmapRegionDecoder`
- **ネットワーク共有**: `jcifs-ng` (SMB1 / SMB2 / SMB3)

---

## ビルド方法

```bash
# デバッグAPKのビルド
./gradlew assembleDebug

# 接続中の実機へインストール
./gradlew installDebug

# ユニットテストの実行
./gradlew testDebugUnitTest
```

---

## ライセンス

本プロジェクトは [MIT License](./LICENSE) のもとで公開されています。
