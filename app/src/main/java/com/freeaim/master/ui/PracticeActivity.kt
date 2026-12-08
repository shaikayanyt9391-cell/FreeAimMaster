package com.freeaim.master.ui

import android.os.Bundle
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.freeaim.master.R
import com.freeaim.master.geometry.AimConfig

class PracticeActivity : AppCompatActivity() {

    private lateinit var tableView: PracticeTableView
    private var bounceCount = 2
    private var threeLines = true
    private var autoExtend = true
    private var themeIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_practice)

        tableView = findViewById(R.id.practiceTableView)
        val btnBack = findViewById<Button>(R.id.btnBack)
        val btn3Line = findViewById<Button>(R.id.btnToggle3Line)
        val btnBounce = findViewById<Button>(R.id.btnToggleBounce)
        val btnTheme = findViewById<Button>(R.id.btnToggleTheme)
        val btnDrill = findViewById<Button>(R.id.btnBankDrill)
        val btnReset = findViewById<Button>(R.id.btnResetRack)
        val btnShoot = findViewById<Button>(R.id.btnShoot)
        val powerSeek = findViewById<SeekBar>(R.id.seekPower)
        val tvPower = findViewById<TextView>(R.id.tvPowerLabel)
        val btnFineLeft = findViewById<Button>(R.id.btnFineLeft)
        val btnFineRight = findViewById<Button>(R.id.btnFineRight)

        autoExtend = intent.getBooleanExtra("autoExtend", true)
        threeLines = intent.getBooleanExtra("threeLines", true)
        bounceCount = intent.getIntExtra("maxBounces", 2)

        fun syncConfig() {
            tableView.aimConfig = AimConfig(
                autoExtend = autoExtend,
                showThreeLines = threeLines,
                maxBounces = bounceCount
            )
            btn3Line.text = if (threeLines) "3-Line: ON" else "3-Line: OFF"
            btnBounce.text = "Bounces: $bounceCount"
        }
        syncConfig()

        btnBack.setOnClickListener { finish() }

        btn3Line.setOnClickListener {
            threeLines = !threeLines
            syncConfig()
        }

        btnBounce.setOnClickListener {
            bounceCount = (bounceCount + 1) % 5
            syncConfig()
        }

        btnTheme.setOnClickListener {
            val themes = TableTheme.entries
            themeIndex = (themeIndex + 1) % themes.size
            tableView.tableTheme = themes[themeIndex]
            btnTheme.text = "Felt: ${themes[themeIndex].label}"
        }

        btnDrill.setOnClickListener { tableView.setupBankDrill() }
        btnReset.setOnClickListener { tableView.resetRack() }

        btnFineLeft.setOnClickListener { tableView.nudgeAngle(-0.5f) }
        btnFineRight.setOnClickListener { tableView.nudgeAngle(0.5f) }

        powerSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvPower.text = "Power: ${progress.coerceAtLeast(10)}%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        btnShoot.setOnClickListener {
            val power = powerSeek.progress.coerceAtLeast(10) / 100f
            tableView.shoot(power)
        }
    }
}
