#!/bin/sh
# Genera los certificados del backend de Gymit y los dos resúmenes que ancla la app.
#
#   ./generar_certificado.sh                 # primera vez, o para renovar
#   EXTRA=192.168.1.50 ./generar_certificado.sh   # añade una IP (móvil por wifi)
#   ROTAR=1 ./generar_certificado.sh         # pasa a la clave de RESERVA (ver LEEME.md)
#
# Deja en certs/:
#   ca.pem / ca.key            autoridad del grupo. ca.pem va dentro de la variante de depuración
#                              (app/src/debug/res/raw/ca_gymit.crt); ca.key NO se
#                              entrega ni se sube a ningún sitio.
#   servidor.key               clave del servidor. Su resumen es el pin ACTUAL.
#   reserva.key                clave de reserva, sin usar. Su resumen es el pin
#                              RESERVA, que la app ya lleva para poder rotar sin
#                              publicar otra versión.
#   servidor.pem               certificado del servidor, firmado por la CA.
#
# Las claves existentes se REUTILIZAN: renovar el certificado (otra caducidad u
# otra IP) no cambia los pines y la app sigue funcionando.

set -e
cd "$(dirname "$0")"
mkdir -p certs
cd certs

DIAS=${DIAS:-825}
SAN="DNS:localhost,IP:127.0.0.1,IP:10.0.2.2"
if [ -n "$EXTRA" ]; then
    SAN="${SAN},IP:${EXTRA}"
fi

if [ -f ca.pem ] && [ ! -f ca.key ]; then
    # Es el caso del paquete entregado: hay CA pero no su clave. Crear otra CA
    # sobrescribiría ca.pem y la variante de prueba dejaría de confiar en el servidor.
    echo "certs/ca.pem existe pero falta certs/ca.key: no se puede reemitir el certificado."
    echo "Usa los certificados que ya hay en certs/ (ver LEEME.md, «Certificados»)."
    exit 1
fi

if [ ! -f ca.key ]; then
    openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 3650 \
        -keyout ca.key -out ca.pem -subj "/C=ES/O=Gymit grupo K/CN=Gymit CA laboratorio" \
        -addext "basicConstraints=critical,CA:TRUE,pathlen:0" \
        -addext "keyUsage=critical,keyCertSign,cRLSign" 2>/dev/null
    echo "Autoridad nueva: certs/ca.pem (copiala a app/src/debug/res/raw/ca_gymit.crt y a torno/src/debug/res/raw/ca_gymit.crt)"
fi

for k in servidor.key reserva.key; do
    [ -f "$k" ] || openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$k" 2>/dev/null
done

if [ -n "$ROTAR" ]; then
    # La reserva pasa a ser la actual y se genera una reserva nueva
    mv servidor.key "retirada-$(date +%Y%m%d).key"
    mv reserva.key servidor.key
    openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out reserva.key 2>/dev/null
    echo "Rotación hecha: la clave de reserva es ahora la del servidor."
fi

openssl req -new -key servidor.key -subj "/C=ES/O=Gymit grupo K/CN=localhost" -out servidor.csr 2>/dev/null
cat > servidor.ext <<EOF
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature
extendedKeyUsage=serverAuth
subjectAltName=${SAN}
EOF
openssl x509 -req -in servidor.csr -CA ca.pem -CAkey ca.key -CAcreateserial \
    -days "$DIAS" -sha256 -extfile servidor.ext -out servidor.pem 2>/dev/null
rm -f servidor.csr servidor.ext ca.srl

pin() {
    openssl pkey -in "$1" -pubout -outform der 2>/dev/null | openssl dgst -sha256 -binary | openssl enc -base64
}

echo "Certificado: certs/servidor.pem  ·  nombres válidos: ${SAN}"
echo
echo "Pines para <pin-set> en network_security_config.xml (app y torno):"
echo "  ACTUAL   $(pin servidor.key)"
echo "  RESERVA  $(pin reserva.key)"
