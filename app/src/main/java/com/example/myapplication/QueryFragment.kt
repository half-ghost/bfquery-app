package com.example.myapplication

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.example.myapplication.R
import com.google.android.material.button.MaterialButton

class QueryFragment : Fragment() {

    private lateinit var etPlayerName: EditText
    private lateinit var btnSearch: MaterialButton
    private lateinit var rgGame: RadioGroup
    private lateinit var rgPlatform: RadioGroup

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_query, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        etPlayerName = view.findViewById(R.id.et_player_name)
        btnSearch = view.findViewById(R.id.btn_search)
        rgGame = view.findViewById(R.id.rg_game)
        rgPlatform = view.findViewById(R.id.rg_platform)

        btnSearch.setOnClickListener {
            performSearch()
        }
    }

    private fun performSearch() {
        val context = context ?: return

        // 1. Check if user is logged in
        if (!SessionManager.isLoggedIn(context)) {
            Toast.makeText(context, getString(R.string.msg_login_required), Toast.LENGTH_SHORT).show()
            return
        }

        // 2. Check player name input
        val playerName = etPlayerName.text.toString().trim()
        if (playerName.isEmpty()) {
            Toast.makeText(context, getString(R.string.msg_input_empty), Toast.LENGTH_SHORT).show()
            return
        }

        // 3. Map selected game
        val game = when (rgGame.checkedRadioButtonId) {
            R.id.rb_bf4 -> "bf4"
            R.id.rb_bfv -> "bfv"
            else -> "bf1"
        }

        // 4. Map selected platform
        val platform = when (rgPlatform.checkedRadioButtonId) {
            R.id.rb_ps4 -> "ps4"
            R.id.rb_xbox -> "xboxone"
            else -> "pc"
        }

        // 5. Start QueryResultActivity
        val intent = Intent(context, QueryResultActivity::class.java).apply {
            putExtra(QueryResultActivity.EXTRA_PLAYER_NAME, playerName)
            putExtra(QueryResultActivity.EXTRA_GAME, game)
            putExtra(QueryResultActivity.EXTRA_PLATFORM, platform)
        }
        startActivity(intent)
    }
}
