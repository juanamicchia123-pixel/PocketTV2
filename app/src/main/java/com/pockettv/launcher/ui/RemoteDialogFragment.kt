package com.pockettv.launcher.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.DialogFragment
import com.pockettv.launcher.R
import com.pockettv.launcher.databinding.DialogRemoteQrBinding
import com.pockettv.launcher.remote.RemoteAccessibilityService
import com.pockettv.launcher.remote.RemoteCommandBus
import com.pockettv.launcher.util.NetworkUtils
import com.pockettv.launcher.util.QrCodeGenerator

class RemoteDialogFragment : DialogFragment() {

    private var _binding: DialogRemoteQrBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = DialogRemoteQrBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.78).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        refreshStates()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ip = NetworkUtils.getLocalIpv4Address()
        val url = if (ip != null) {
            "http://$ip:${RemoteCommandBus.serverPort}"
        } else {
            getString(R.string.no_wifi_hint)
        }

        binding.tvDialogUrl.text = url
        if (ip != null) {
            binding.ivQrCode.setImageBitmap(QrCodeGenerator.generate(url, 480))
        }

        binding.btnEnableAccessibility.setOnClickListener {
            android.widget.Toast.makeText(
                requireContext(),
                "Busca 'PocketTV Control Remoto' y actívalo para mover botones en Netflix/Disney+",
                android.widget.Toast.LENGTH_LONG
            ).show()
            runCatching {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        binding.btnOverlayPermission.setOnClickListener {
            runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${requireContext().packageName}")
                )
                startActivity(intent)
            }
        }

        binding.btnSetDefaultHome.setOnClickListener {
            runCatching {
                startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            }
        }

        binding.btnCloseDialog.setOnClickListener {
            dismiss()
        }

        binding.btnCloseDialog.requestFocus()
    }

    private fun refreshStates() {
        if (_binding == null) return
        val a11yOn = RemoteAccessibilityService.isEnabled
        binding.btnEnableAccessibility.text = if (a11yOn) {
            getString(R.string.remote_dialog_accessibility_on)
        } else {
            getString(R.string.remote_dialog_accessibility_off)
        }

        val overlayOn = Settings.canDrawOverlays(requireContext())
        binding.btnOverlayPermission.text = if (overlayOn) {
            "Cambio rápido de apps: ACTIVO"
        } else {
            getString(R.string.remote_dialog_overlay_btn)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
