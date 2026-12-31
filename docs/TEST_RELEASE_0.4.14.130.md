# Arena oraja 0.4.14.130 任意test

0.4.14.129 の全機能を保持し、PR #617（#615、#616 を含む）の beatoraja 0.9.0 選択移植を追加します。
- 保存の保護：リプレイ・コース・難易度表を一時ファイル経由で置換。既存の自己ベストを読めない場合は更新と自動リプレイ保存を止めて通知
- 楽曲DB：切断中のルートや似た名前のフォルダを誤って削除しない。全体再構築は先に全削除しない。演奏中の更新要求は終了後に実行
- コースのリプレイ・自動演奏・練習では自己ベストとプレイ回数を更新しない
- スキン描画と BGA の軽量化、JSON/Lua の offsetcenter
- WAV（拡張形式・32bit整数）対応、出力のクリップ、ASIO などの書込失敗からの復帰、BGM の待機方法の変更
- 通常単曲の新しいリプレイは判定アルゴリズムとゲージ自動移行を復元
- 素材は拡張子の大文字小文字が違っても検索し、欠損件数を通知
- IR が使えない場合もローカルのライバルを参照
plugin0.0.82、launcher0.2.30、stable、mandatoryは維持します。

実ゲーム/launcherでの確認、一般告知は含みません。確認手順は [移植メモ](BEATORAJA_090.md) を参照してください。
特に ASIO4ALL の切断復帰、音と映像の同期、実対戦、実 IR、実データの引き継ぎは未確認です。

## Optional test scope (English)

Preserves all 0.4.14.129 features. Adds PR #617 (#615, includes #616), a selective
beatoraja 0.9.0 port: protected saves for replays, courses, tables and personal
bests; safer song database updates; no personal-best or play-count writes from
course replay, autoplay or practice; lighter skin and BGA rendering; wider WAV
support, output clipping and recovery from failed audio writes; replay rule
restoration; case-insensitive resource fallback; local rivals without IR.
Plugin 0.0.82 and launcher 0.2.30 remain. Physical acceptance remains
operator-run.
