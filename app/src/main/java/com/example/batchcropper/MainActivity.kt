package com.example.batchcropper

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.canhub.cropper.CropImageContract
import com.canhub.cropper.CropImageContractOptions
import com.canhub.cropper.CropImageOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var btnSelecionarImagens: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var tvProgresso: TextView

    private var urisSelecionados: List<Uri> = emptyList()

    // 1. Contrato para selecionar múltiplas imagens da galeria
    private val pickMultipleImages = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        if (uris.isNotEmpty()) {
            urisSelecionados = uris
            iniciarCropPrimeiraImagem(uris.first())
        }
    }

    // 2. Contrato para a biblioteca de Crop
    private val cropImage = registerForActivityResult(CropImageContract()) { result ->
        if (result.isSuccessful) {
            // O utilizador terminou de cortar a primeira imagem.
            // Extraímos o retângulo de corte (as coordenadas)
            val cropRect = result.cropRect 
            
            if (cropRect != null) {
                // Guardamos também a primeira imagem já cortada que a biblioteca nos devolve
                val primeiraImagemCortadaUri = result.uriContent
                
                // Iniciamos o processamento em lote para as restantes imagens
                processarLoteDeImagens(cropRect, primeiraImagemCortadaUri)
            } else {
                Toast.makeText(this, "Erro ao obter as coordenadas de corte.", Toast.LENGTH_SHORT).show()
            }
        } else {
            // O utilizador cancelou o corte
            val exception = result.error
            Toast.makeText(this, "Corte cancelado.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnSelecionarImagens = findViewById(R.id.btnSelecionarImagens)
        progressBar = findViewById(R.id.progressBar)
        tvProgresso = findViewById(R.id.tvProgresso)

        btnSelecionarImagens.setOnClickListener {
            // Lança o seletor pedindo apenas imagens
            pickMultipleImages.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
    }

    private fun iniciarCropPrimeiraImagem(uri: Uri) {
        // Opções de visualização para o utilizador
        val opcoes = CropImageOptions(
            guidelines = com.canhub.cropper.CropImageView.Guidelines.ON,
            activityTitle = "Define o corte padrão",
            showCropOverlay = true,
            showCropLabel = true,
            autoZoomEnabled = true,
            multiTouchEnabled = true,
            // Afastar o overlay das bordas para evitar o gesto de voltar do Android
            initialCropWindowPaddingRatio = 0.15f,
            // Melhorar a área de toque dos cantos
            borderCornerOffset = 8f,
            borderCornerLength = 40f,
            borderCornerThickness = 4f
        )
        
        cropImage.launch(
            CropImageContractOptions(uri = uri, cropImageOptions = opcoes)
        )
    }

    private fun processarLoteDeImagens(cropRect: Rect, primeiraImagemCortadaUri: Uri?) {
        // Esconder o botão e mostrar a barra de progresso
        btnSelecionarImagens.visibility = View.GONE
        progressBar.visibility = View.VISIBLE
        tvProgresso.visibility = View.VISIBLE

        // Usamos as corrotinas para processar sem travar a interface do utilizador
        lifecycleScope.launch(Dispatchers.IO) {
            val total = urisSelecionados.size
            var sucesso = 0

            for ((index, uri) in urisSelecionados.withIndex()) {
                try {
                    // Atualiza o texto no ecrã (precisa ser na Main Thread)
                    withContext(Dispatchers.Main) {
                        tvProgresso.text = "A processar imagem ${index + 1} de $total..."
                    }

                    // Se for a primeira imagem e já a temos cortada pela biblioteca, só a copiamos (opcional). 
                    // Para garantir consistência perfeita, vamos aplicar o nosso código a todas, incluindo a primeira.
                    
                    val bitmapOriginal = obterBitmapDoUri(uri)
                    
                    if (bitmapOriginal != null) {
                        // Segurança: Garantir que o retângulo não é maior que a imagem atual 
                        // (útil se as screenshots tiverem resoluções diferentes)
                        val safeLeft = Math.max(0, cropRect.left)
                        val safeTop = Math.max(0, cropRect.top)
                        val safeWidth = Math.min(bitmapOriginal.width - safeLeft, cropRect.width())
                        val safeHeight = Math.min(bitmapOriginal.height - safeTop, cropRect.height())

                        // Aplicar o corte
                        val bitmapCortado = Bitmap.createBitmap(
                            bitmapOriginal, 
                            safeLeft, 
                            safeTop, 
                            safeWidth, 
                            safeHeight
                        )

                        // Guardar a imagem na galeria
                        salvarImagemNaGaleria(bitmapCortado, "CropBatch_${System.currentTimeMillis()}_$index.png")
                        sucesso++
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // Quando terminar o ciclo, volta à interface principal
            withContext(Dispatchers.Main) {
                btnSelecionarImagens.visibility = View.VISIBLE
                progressBar.visibility = View.GONE
                tvProgresso.visibility = View.GONE
                Toast.makeText(this@MainActivity, "Concluído! $sucesso imagens guardadas na galeria.", Toast.LENGTH_LONG).show()
            }
        }
    }

    // --- FUNÇÕES AUXILIARES ---

    private fun obterBitmapDoUri(uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.isMutableRequired = true
                }
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.getBitmap(contentResolver, uri)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun salvarImagemNaGaleria(bitmap: Bitmap, nomeFicheiro: String) {
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, nomeFicheiro)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            // A partir do Android 10, guardamos na pasta Pictures
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/BatchCropper")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
        
        uri?.let {
            contentResolver.openOutputStream(it)?.use { outputStream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            }
            
            // Avisar o sistema que terminámos de escrever o ficheiro
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentValues.clear()
                contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                contentResolver.update(it, contentValues, null, null)
            }
        }
    }
}
