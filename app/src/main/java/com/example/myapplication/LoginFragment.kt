package com.example.myapplication

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton

class LoginFragment : Fragment() {

    private lateinit var layoutUnlogged: LinearLayout
    private lateinit var layoutLogged: LinearLayout
    private lateinit var tvSessionInfo: TextView
    private lateinit var btnLogin: MaterialButton
    private lateinit var btnLogout: MaterialButton

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_login, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        layoutUnlogged = view.findViewById(R.id.layout_unlogged)
        layoutLogged = view.findViewById(R.id.layout_logged)
        tvSessionInfo = view.findViewById(R.id.tv_session_info)
        btnLogin = view.findViewById(R.id.btn_login)
        btnLogout = view.findViewById(R.id.btn_logout)

        btnLogin.setOnClickListener {
            val intent = Intent(requireContext(), WebLoginActivity::class.java)
            startActivity(intent)
        }

        btnLogout.setOnClickListener {
            SessionManager.clearSession(requireContext())
            updateUiState()
        }
    }

    override fun onResume() {
        super.onResume()
        updateUiState()
    }

    private fun updateUiState() {
        val context = context ?: return
        val session = SessionManager.getSession(context)
        if (session != null) {
            layoutUnlogged.visibility = View.GONE
            layoutLogged.visibility = View.VISIBLE
            val maskedRemid = if (session.remid.length > 10) session.remid.take(6) + "..." + session.remid.takeLast(4) else session.remid
            val maskedSid = if (session.sid.length > 10) session.sid.take(6) + "..." + session.sid.takeLast(4) else session.sid
            tvSessionInfo.text = "Session 已保存至私有存储目录\nremid: $maskedRemid\nsid: $maskedSid"
        } else {
            layoutUnlogged.visibility = View.VISIBLE
            layoutLogged.visibility = View.GONE
        }
    }
}
