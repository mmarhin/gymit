package es.uma.seguridad.gymit.datos

import android.content.Context
import androidx.room.*

/* ==========================================================================
   LA COPIA LOCAL DEL HISTORIAL, CIFRADA POR CAMPOS (P3.1)

   Sirve para enseñar las entradas del socio sin conexión. En el Bloque II era
   SQLite en claro con el usuario en la columna `propietario`.

   Ahora:
   - `titulo` y `contenido` van cifrados con la clave gymit_datos (AES-GCM,
     Keystore), en base64. Los cifra y descifra el Repositorio.
   - `propietario` es el SHA-256 del usuario, no el usuario.
   - `fecha` se queda en claro, a propósito: la consulta ordena por ella. Lo
     que revela (los días en que hubo entradas) está declarado en el apartado 5
     del documento de diseño.

   Por qué cifrado por campos y no SQLCipher: añadiría una biblioteca nativa
   más (otra dependencia que no elegimos del todo, P3.3 paso 7) para proteger
   una tabla de cuatro columnas. El cifrado por campos deja ver la forma de la
   tabla y el número de filas; se acepta.

   Se sube a la versión 2 y se descarta la copia anterior al migrar: era una
   caché en claro y no hay nada que conservar de ella.
   ========================================================================== */

@Entity(tableName = "entradas")
data class EntradaEntidad(
    @PrimaryKey val id: Int,
    val titulo: String,
    val contenido: String,
    val fecha: String,
    val propietario: String
)

@Dao
interface EntradaDao {

    @Query("SELECT * FROM entradas WHERE propietario = :propietario ORDER BY fecha DESC, id DESC")
    suspend fun obtenerDe(propietario: String): List<EntradaEntidad>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardar(entradas: List<EntradaEntidad>)

    @Query("DELETE FROM entradas WHERE propietario = :propietario")
    suspend fun borrarDe(propietario: String)

    @Query("DELETE FROM entradas")
    suspend fun borrarTodo()
}

@Database(entities = [EntradaEntidad::class], version = 2, exportSchema = false)
abstract class BaseDatos : RoomDatabase() {

    abstract fun entradaDao(): EntradaDao

    companion object {

        @Volatile private var instancia: BaseDatos? = null

        fun obtener(contexto: Context): BaseDatos =
            instancia ?: synchronized(this) {
                instancia ?: Room.databaseBuilder(
                    contexto.applicationContext,
                    BaseDatos::class.java,
                    NOMBRE_FICHERO
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build().also { instancia = it }
            }

        const val NOMBRE_FICHERO = "gymit.db"
    }
}
