import Link from 'next/link';
import Navbar from '@/components/Navbar';
import Footer from '@/components/Footer';
import { ArrowLeft, Shield } from 'lucide-react';

export const metadata = {
  title: '隱私權政策 (Privacy Policy) - FitnessRider',
  description: 'FitnessRider 隱私權保護政策與個人資料處理規範。',
};

export default function PrivacyPolicy() {
  return (
    <div className="min-h-screen bg-zinc-950 text-zinc-100">
      <Navbar />
      <main className="mx-auto max-w-4xl px-4 py-16 sm:px-6 lg:px-8">
        <Link
          href="/"
          className="inline-flex items-center gap-2 text-sm text-emerald-400 hover:text-emerald-300 mb-8 font-medium"
        >
          <ArrowLeft className="h-4 w-4" />
          返回首頁
        </Link>

        <div className="flex items-center gap-3 mb-6">
          <div className="p-3 rounded-2xl bg-emerald-500/10 border border-emerald-500/30 text-emerald-400">
            <Shield className="h-6 w-6" />
          </div>
          <div>
            <h1 className="text-3xl font-extrabold text-white">隱私權政策 (Privacy Policy)</h1>
            <p className="text-xs text-zinc-500 mt-1">最後更新日期：2026 年 10 月 13 日</p>
          </div>
        </div>

        <div className="prose prose-invert max-w-none space-y-8 text-zinc-300 text-sm leading-relaxed border-t border-zinc-800 pt-8">
          <section>
            <h2 className="text-lg font-bold text-white mb-3">1. 引言與承諾</h2>
            <p>
              FitnessRider（以下簡稱「本系統」、「我們」）深知個人隱私與資料安全的重要性。本隱私權政策旨在透明說明我們如何搜集、使用、保存及保護您在使用 FitnessRider 應用程式及相關服務時所提供的資訊。我們嚴格遵守相關隱私保護法規，絕不販售您的個人資訊予任何第三方。
            </p>
          </section>

          <section>
            <h2 className="text-lg font-bold text-white mb-3">2. 我們搜集的資訊種類與用途</h2>
            <ul className="list-disc pl-5 space-y-2 text-zinc-400">
              <li>
                <strong className="text-zinc-200">帳號基本資料：</strong>
                當您註冊帳號時，我們會收集您的電子郵件地址與教練暱稱，作為身分識別、登入驗證及訂閱狀態查詢之用。
              </li>
              <li>
                <strong className="text-zinc-200">設備唯一識別碼 (Device Fingerprint)：</strong>
                為保障正版單機授權政策，防止單一帳號在多台設備同時被非授權共享，系統會在您登入時讀取設備供應商識別碼（iOS 之 <code>identifierForVendor</code> 或 Android 之 <code>ANDROID_ID</code>）及設備型號。此資訊僅用於伺服器端比對是否為同一綁定設備，不具備跨應用程式追蹤之功能。
              </li>
              <li>
                <strong className="text-zinc-200">本機音樂與課表資料：</strong>
                您在 App 內匯入的音樂檔案（MP3、AAC）與編排之課表資料，<strong>100% 僅儲存於您設備的本機沙盒中</strong>。我們不會將您的任何音訊檔案上傳至雲端伺服器。
              </li>
              <li>
                <strong className="text-zinc-200">其他音樂 App 的「正在播放」資訊（僅限 Android，選用）：</strong>
                若您在 Android 設定中授予 FitnessRider「通知存取權」，App 會在您的設備本機讀取 Spotify、KKBOX 等其他音樂 App 目前播放的曲名、長度與播放進度，用來讓課堂畫面跟上實際播放的歌曲，並可從課堂畫面控制該音樂 App 的播放、暫停與切歌。<strong>這些資訊只在您的設備本機使用，不會上傳至伺服器，也不會與任何第三方分享</strong>。只有兩種情況會把曲名或長度存進您本機的課表：您按下「帶入正在播放的歌」時，以及課表中同名曲目的長度與實際不符、由 App 自動校正時。我們不會讀取或儲存任何通知內容。您可隨時在系統設定中撤銷此權限，撤銷後相關功能自動停用，其餘功能不受影響。
              </li>
              <li>
                <strong className="text-zinc-200">當機與播放異常診斷（Firebase Crashlytics）：</strong>
                當 App 當機、無回應或課堂播放中音樂異常停止時，App 會透過 Google 的 Firebase Crashlytics 傳送診斷報告，內容包含錯誤發生位置、設備型號、作業系統版本、App 版本、一組隨機產生的安裝識別碼，以及發生前的播放操作紀錄（例如第幾首、播放速度、播放進度）。<strong>報告不包含曲名、音樂檔案、課表內容或您的帳號資料</strong>，僅用於找出並修正程式錯誤。
              </li>
            </ul>
          </section>

          <section>
            <h2 className="text-lg font-bold text-white mb-3">3. 支付與金流安全</h2>
            <p>
              本系統之內購訂閱服務係透過 Apple App Store 與 Google Play 官方支付系統處理，並採用經業界嚴格認證的 RevenueCat 進行跨平台收據驗證。<strong>我們不會接觸、紀錄或儲存您的信用卡號碼、銀行帳戶或任何敏感金融資訊</strong>。
            </p>
          </section>

          <section>
            <h2 className="text-lg font-bold text-white mb-3">4. 資料保存與安全性</h2>
            <p>
              所有帳號密碼皆採用業界標準的 bcrypt 單向強加密演算法雜湊後保存；所有與伺服器之通訊均透過嚴格的 HTTPS (TLS 1.3) 加密傳輸通道進行。
            </p>
          </section>

          <section>
            <h2 className="text-lg font-bold text-white mb-3">5. 您的權利 (權限行使與帳號刪除)</h2>
            <p>
              您隨時有權向我們查詢、閱覽、補充或更正您的個人資料。若您希望刪除 FitnessRider 帳號及相關之設備綁定紀錄，可透過下方聯絡信箱向客服提出「帳號刪除請求」，我們將於確認身分後 7 個工作日內自伺服器完全抹除您的帳號與設備關聯資料。
            </p>
          </section>

          <section>
            <h2 className="text-lg font-bold text-white mb-3">6. 聯繫我們</h2>
            <p>
              如果您對本隱私權政策有任何疑問、意見或行使權益之請求，歡迎透過官方客服信箱與我們聯繫：<br />
              <a href="mailto:support@fitnessrider.app" className="text-emerald-400 hover:underline">
                support@fitnessrider.app
              </a>
            </p>
          </section>
        </div>
      </main>
      <Footer />
    </div>
  );
}
