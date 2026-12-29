package com.thelight.inventorybuanaapp

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.widget.ArrayAdapter
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.thelight.inventorybuanaapp.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        // Setup Dropdown
        val opsiPosisi = listOf("Direktur", "Manager", "Karyawan")
        val adapter = object : ArrayAdapter<String>(this, R.layout.list_item_position, R.id.tv_item_text, opsiPosisi) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val view = super.getView(position, convertView, parent)
                val divider = view.findViewById<android.view.View>(R.id.divider_line)
                
                // Sembunyikan garis pembatas untuk item terakhir agar tidak menabrak rounded corner
                if (position == (count - 1)) {
                    divider.visibility = android.view.View.GONE
                } else {
                    divider.visibility = android.view.View.VISIBLE
                }
                return view
            }
        }
        binding.actPosition.setAdapter(adapter)

        // Reset error saat user mulai memilih (klik dropdown)
        binding.actPosition.setOnClickListener {
            binding.tilPosition.error = null
        }

        // Reset error saat item sudah dipilih
        binding.actPosition.setOnItemClickListener { _, _, _, _ ->
            binding.tilPosition.error = null
        }

        val radiusPx = 12 * resources.displayMetrics.density
        val boksMenyatu = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, radiusPx, radiusPx, radiusPx, radiusPx)
        }
        binding.actPosition.setDropDownBackgroundDrawable(boksMenyatu)

        binding.actPosition.post {
            binding.actPosition.dropDownVerticalOffset = -radiusPx.toInt()
        }

        // Logic Tombol
        binding.btnSelanjutnya.setOnClickListener {
            val roleTerpilih = binding.actPosition.text.toString()

            if (roleTerpilih.isEmpty()) {
                binding.tilPosition.error = "Anda wajib memilih posisi terlebih dahulu!"
            } else {
                binding.tilPosition.error = null

                val intent = Intent(this, LoginActivity::class.java)
                intent.putExtra("EXTRA_ROLE", roleTerpilih)
                startActivity(intent)

                // Menggunakan cara standar tanpa file XML tambahan
                @Suppress("DEPRECATION")
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }
        }
    }
}