/**
 * Script Helper untuk membuat atau mengkonfigurasi akun Super User di Firebase.
 *
 * Penggunaan:
 * 1. Di folder functions/, jalankan: npm install
 * 2. Set service account key jika diperlukan, atau jalankan melalui environment gcloud/firebase:
 *    node create_superuser.js
 */

const { initializeApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore } = require("firebase-admin/firestore");

initializeApp();

async function createOrUpdateSuperUser() {
  const email = process.env.SUPERUSER_EMAIL?.toLowerCase().trim();
  const password = process.env.SUPERUSER_PASSWORD;
  if (!email || !password) {
    throw new Error(
      "Set SUPERUSER_EMAIL and SUPERUSER_PASSWORD environment variables before running this script."
    );
  }
  const nama = "Super User";
  const gelar = "Direktur";
  const allowedRoles = ["Direktur", "Manager", "Karyawan"];

  console.log(`[INFO] Memproses pembuatan/pembaruan Super User (${email})...`);

  // 1. Firebase Authentication
  let userRecord;
  try {
    userRecord = await getAuth().getUserByEmail(email);
    console.log(`[AUTH] Akun ${email} sudah ada (UID: ${userRecord.uid}). Memperbarui password...`);
    await getAuth().updateUser(userRecord.uid, {
      password: password,
      displayName: nama,
    });
  } catch (error) {
    if (error.code === "auth/user-not-found") {
      console.log(`[AUTH] Akun ${email} belum ada. Membuat akun baru di Firebase Auth...`);
      userRecord = await getAuth().createUser({
        email: email,
        password: password,
        displayName: nama,
        emailVerified: true,
      });
      console.log(`[AUTH] Akun berhasil dibuat dengan UID: ${userRecord.uid}`);
    } else {
      console.error("[AUTH] Error:", error.message);
      throw error;
    }
  }

  // 2. Firestore Document `users/{email}`
  console.log(`[FIRESTORE] Memperbarui dokumen users/${email}...`);
  const userRef = getFirestore().collection("users").doc(email);
  await userRef.set(
    {
      nama: nama,
      gelar: gelar,
      allowedRoles: allowedRoles,
      phone: "",
      profile_url: "",
    },
    { merge: true }
  );

  console.log(`[SUKSES] Akun Super User ${email} berhasil dikonfigurasi!`);
  console.log(`- Gelar Utama: ${gelar}`);
  console.log(`- Allowed Roles: ${allowedRoles.join(", ")}`);
}

createOrUpdateSuperUser().catch((err) => {
  console.error("[GAGAL] Penyiapan akun super user gagal:", err);
  process.exit(1);
});
