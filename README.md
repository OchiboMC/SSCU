# Super Smash Crafters Ultimate (SSCU)

Minecraft **26.3** (Fabric Loader `0.20.1+`, Fabric API, Java 25) 向けのスマブラ風スマッシュ溜め攻撃＆フィニッシュ演出MODです。

## 主な機能

### 1. 剣の溜め攻撃（スマッシュ攻撃）
- 剣を持って地上で移動キーを押しながら左クリック長押し（0.1秒の猶予あり）で溜め攻撃に移行します。
- 1.0秒かけてダメージ倍率が `1.0x` → `1.4x` まで線形で上昇します。
- 溜め中は右横からの専用カメラ・溜めポーズ・震え演出・白い発光波が入り、離すと前方に踏み込みながら振り抜きます（確定クリティカル・スイープ演出・ノックバック付き）。

### 2. フィニッシュ演出（撃破カットイン＆吹っ飛び）
以下の攻撃でモブを倒したときに、1.0秒間のフィニッシュ演出が発生します（通常のクリティカルヒットでは発生しません）：
- **剣の溜め攻撃**
- **メイスのスマッシュ攻撃**
- **槍の右クリック突進攻撃**（視線方向の相対速度 `7.0 block/s` 以上）

演出内容：
- 専用フルスクリーンシェーダー（赤い衝撃波・パーティクル・稲妻・トゲボール・集中線）＋攻撃者・対象モブのみ前面描画（近距離ディザリング透過対応）
- 0.1倍速スローモーション＆演出中の無敵・赤発光維持（マルチプレイ同期対応）
- 周囲のブロックに埋まらないランダム横斜めカメラワーク（7ブロック未満はプレイヤーとモブを両方収め、7ブロック以上はモブのヒットボックスに応じてズーム調整）
- ヒットストップ後の吹っ飛び＆死亡パーティクルエミッタ
- 攻撃者本人には距離減衰なしの UI 音、周囲の他プレイヤーには対象モブの位置から 3D 減衰音で再生

### 3. サウンドのゲーム内調整コマンド
`/sscu sound` コマンドおよび `config/sscu_sounds.json` で `impact` / `launch` / `burst` のサウンドを編集・テストできます。

```text
/sscu sound list [group]
/sscu sound add <group> <sound> <volume> <pitch> [count]
/sscu sound set <group> <index> <volume> <pitch>
/sscu sound remove <group> <index>
/sscu sound test <group>
/sscu sound reset [group]
/sscu sound reload
```

## ビルド方法

Modrinth App で Fabric `26.3-0.20.1` をインストールした環境（または `-PmodrinthMeta=<metaパス>` 指定）と Java 25 が必要です。

```powershell
.\gradlew.bat build
```

出力先: `build/libs/super-smash-crafters-ultimate-fabric-26.3-1.0.0.jar`
