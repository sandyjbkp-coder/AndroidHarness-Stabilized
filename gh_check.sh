#!/system/bin/sh
export PREFIX=/data/local/tmp/androidharness/com.androidharness.app.ci.debug/linux
export PATH=$PREFIX/bin:$PATH
export LD_LIBRARY_PATH=$PREFIX/lib
export SSL_CERT_FILE=$PREFIX/etc/tls/cacert.pem
export CURL_CA_BUNDLE=$PREFIX/etc/tls/cacert.pem
"$PREFIX/bin/gh" --version
