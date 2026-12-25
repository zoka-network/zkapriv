<#
.SYNOPSIS
  La clave que firma el APK de ZKAPriv para la mainnet: una propia, nunca la
  de la testnet (decisión del usuario del 10/12/2026).

.DESCRIPTION
  La clave vive en %APPDATA%\Zoka\zkapriv-mainnet-signing:
    zkapriv-mainnet-release.p12   el almacén PKCS12 con la clave y su certificado
    store-password.dpapi          su contraseña, cifrada con DPAPI para este
                                  usuario de Windows
  La contraseña se genera al azar al crear la clave; nadie la escribe ni la ve.
  Solo se descifra al compilar y se pasa a Gradle por variables de entorno.

  -Crear      genera la clave (nunca pisa una existente) y muestra su huella.
  -Huella     muestra la huella SHA-256 del certificado (es pública).
  -Compilar   arma el APK release de la mainnet, firmado. Pide -Api y
              -Explorer, las direcciones de la mainnet, y -Genesis, el hash
              del bloque 1 que firman sus checkpoints. Las claves de un
              ensayo nunca van en este APK: el de un ensayo se arma en debug
              (README, «The mainnet app»).
  -Respaldar  copia la clave a -Destino protegida con una contraseña que
              elegís vos (sin ella la copia no sirve). Con -ContrasenaNueva
              genera una al azar y la guarda en ese archivo, que va en otra
              carpeta que la copia; si no, la pide por teclado.
  -Restaurar  lo inverso, en una PC nueva, desde -Origen. Lo corre el usuario.

.EXAMPLE
  .\scripts\clave-apk-mainnet.ps1 -Crear
  .\scripts\clave-apk-mainnet.ps1 -Respaldar -Destino <carpeta de la copia>
  .\scripts\clave-apk-mainnet.ps1 -Compilar -Api https://api.ejemplo -Explorer https://ejemplo -Genesis <64 hex>
#>
[CmdletBinding()]
param(
    [switch]$Crear,
    [switch]$Huella,
    [switch]$Compilar,
    [switch]$Respaldar,
    [switch]$Restaurar,
    [string]$Api,
    [string]$Explorer,
    [string]$Genesis,
    [string]$Destino,
    [string]$Origen,
    [string]$ContrasenaNueva
)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

$Carpeta = Join-Path $env:APPDATA 'Zoka\zkapriv-mainnet-signing'
$Almacen = Join-Path $Carpeta 'zkapriv-mainnet-release.p12'
$ClaveDpapi = Join-Path $Carpeta 'store-password.dpapi'
$Copia = 'zkapriv-mainnet-release-respaldo.p12'
$Alias = 'zkapriv-mainnet'
$Jdk = if ($env:ZKAPRIV_JAVA_HOME) { $env:ZKAPRIV_JAVA_HOME } else { 'C:\Program Files\Java\jdk-17' }
$Keytool = Join-Path $Jdk 'bin\keytool.exe'
$Repo = Split-Path -Parent $PSScriptRoot
$VarClave = 'ZKAPRIV_MAINNET_KEYSTORE_PASSWORD'
$VarCopia = 'ZKAPRIV_BACKUP_PASSWORD'

# Las carpetas de la copia no tienen valor por omisión: cada uno elige
# dónde guarda la suya, y esa ruta no va en un repositorio público.
if ($Respaldar -and -not $Destino) { throw 'Falta -Destino: la carpeta donde va la copia (fuera de esta PC si se puede).' }
if ($Restaurar -and -not $Origen) { throw 'Falta -Origen: la carpeta donde está la copia.' }

$elegidas = @($Crear, $Huella, $Compilar, $Respaldar, $Restaurar) | Where-Object { $_ }
if (@($elegidas).Count -ne 1) {
    throw 'Elegí una sola acción: -Crear, -Huella, -Compilar, -Respaldar o -Restaurar.'
}
if (-not (Test-Path $Keytool)) {
    throw "No encuentro keytool en $Keytool (hace falta el JDK 17; otra carpeta: ZKAPRIV_JAVA_HOME)."
}

# Un programa de consola, sin que PowerShell 5.1 tome lo que escribe en stderr
# como un error: decide su código de salida.
function Invoke-Programa([string]$Exe, [string[]]$Argumentos) {
    $antes = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $salida = & $Exe @Argumentos 2>&1 | ForEach-Object { "$_" }
        $codigo = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $antes
    }
    if ($codigo -ne 0) {
        throw "$([IO.Path]::GetFileName($Exe)) terminó con $codigo`n$($salida -join "`n")"
    }
    return $salida
}

function New-Contrasena {
    $bytes = New-Object byte[] 32
    $azar = [Security.Cryptography.RandomNumberGenerator]::Create()
    $azar.GetBytes($bytes)
    $azar.Dispose()
    # Base64 sin + / =: keytool y Gradle la toman tal cual.
    return ([Convert]::ToBase64String($bytes) -replace '[+/=]', '')
}

function Save-Contrasena([string]$Texto) {
    ConvertTo-SecureString $Texto -AsPlainText -Force |
        ConvertFrom-SecureString |
        Set-Content -Encoding ascii -Path $ClaveDpapi
}

function Get-Contrasena {
    if (-not ((Test-Path $Almacen) -and (Test-Path $ClaveDpapi))) {
        throw "No hay clave de la mainnet en $Carpeta. Creala con -Crear o traela con -Restaurar."
    }
    $segura = (Get-Content -Raw $ClaveDpapi).Trim() | ConvertTo-SecureString
    return ConvertTo-Texto $segura
}

function ConvertTo-Texto([Security.SecureString]$Segura) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Segura)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
    } finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}

function Read-ContrasenaNueva {
    $primera = ConvertTo-Texto (Read-Host 'Contraseña para la copia (la elegís vos, al menos 12 caracteres)' -AsSecureString)
    $segunda = ConvertTo-Texto (Read-Host 'Repetila' -AsSecureString)
    if ($primera -cne $segunda) { throw 'Las dos contraseñas no coinciden. No se hizo nada.' }
    if ($primera.Length -lt 12) { throw 'Tiene menos de 12 caracteres. No se hizo nada.' }
    return $primera
}

function Show-Huella([string]$Archivo, [string]$Variable) {
    $lineas = Invoke-Programa $Keytool @('-list', '-v', '-keystore', $Archivo, '-storetype', 'PKCS12',
        '-alias', $Alias, '-storepass:env', $Variable)
    $huella = $lineas | Where-Object { $_ -match '^\s*SHA256:' } | Select-Object -First 1
    if (-not $huella) { throw 'keytool no mostró la huella SHA-256.' }
    $texto = ($huella -replace '^\s*SHA256:\s*', '').Trim()
    Write-Host "Huella SHA-256 del certificado de ZKAPriv (mainnet): $texto"
    return $texto
}

function Clear-Variables {
    foreach ($nombre in @($VarClave, $VarCopia, 'ZKAPRIV_MAINNET_KEYSTORE')) {
        Remove-Item "Env:$nombre" -ErrorAction SilentlyContinue
    }
}

try {
    if ($Crear) {
        if ((Test-Path $Almacen) -or (Test-Path $ClaveDpapi)) {
            throw "Ya hay una clave en $Carpeta. No se pisa: una clave nueva haría otra app para Android."
        }
        New-Item -ItemType Directory -Force -Path $Carpeta | Out-Null
        $contrasena = New-Contrasena
        # Primero la contraseña: un almacén sin ella no se puede abrir nunca más.
        Save-Contrasena $contrasena
        Set-Item "Env:$VarClave" $contrasena
        try {
            Invoke-Programa $Keytool @('-genkeypair', '-keystore', $Almacen, '-storetype', 'PKCS12',
                '-alias', $Alias, '-keyalg', 'RSA', '-keysize', '4096', '-sigalg', 'SHA256withRSA',
                '-validity', '36500', '-dname', 'CN=ZKAPriv, O=Zoka Network',
                '-storepass:env', $VarClave) | Out-Null
        } catch {
            Remove-Item -Force $ClaveDpapi -ErrorAction SilentlyContinue
            Remove-Item -Force $Almacen -ErrorAction SilentlyContinue
            throw
        }
        if ((Get-Contrasena) -cne $contrasena) { throw 'La contraseña guardada no coincide.' }
        Show-Huella $Almacen $VarClave | Out-Null
        Write-Host "Clave creada en $Carpeta. Falta la copia: .\scripts\clave-apk-mainnet.ps1 -Respaldar"
    }
    elseif ($Huella) {
        Set-Item "Env:$VarClave" (Get-Contrasena)
        Show-Huella $Almacen $VarClave | Out-Null
    }
    elseif ($Compilar) {
        if (-not $Api -or -not $Explorer) {
            throw 'La app de la mainnet necesita -Api y -Explorer (las direcciones de la mainnet).'
        }
        if ($Genesis -notmatch '^\s*[0-9a-fA-F]{64}\s*$') {
            throw 'La app de la mainnet necesita -Genesis, el hash del bloque 1 (64 hex).'
        }
        Set-Item "Env:$VarClave" (Get-Contrasena)
        Set-Item 'Env:ZKAPRIV_MAINNET_KEYSTORE' $Almacen
        $antesJava = $env:JAVA_HOME
        $env:JAVA_HOME = $Jdk
        Push-Location $Repo
        try {
            $gradle = Join-Path $Repo 'gradlew.bat'
            & $gradle 'assembleRelease' '-Pzkapriv.network=mainnet' "-Pzkapriv.api=$Api" "-Pzkapriv.explorer=$Explorer" "-Pzkapriv.checkpointGenesis=$($Genesis.Trim())"
            if ($LASTEXITCODE -ne 0) { throw "Gradle terminó con $LASTEXITCODE" }
        } finally {
            Pop-Location
            $env:JAVA_HOME = $antesJava
        }
        $apk = Join-Path $Repo 'app\build\outputs\apk\release\app-release.apk'
        Write-Host "APK de la mainnet firmado: $apk"
    }
    elseif ($Respaldar) {
        Set-Item "Env:$VarClave" (Get-Contrasena)
        $destinoArchivo = Join-Path $Destino $Copia
        if (Test-Path $destinoArchivo) { throw "Ya hay una copia en $destinoArchivo. No se pisa." }
        if ($ContrasenaNueva) {
            # Al azar, a un archivo aparte; no se muestra.
            if (Test-Path $ContrasenaNueva) { throw "Ya existe $ContrasenaNueva. No se pisa." }
            $carpetaContrasena = Split-Path -Parent ([IO.Path]::GetFullPath($ContrasenaNueva))
            if ($carpetaContrasena -eq [IO.Path]::GetFullPath($Destino).TrimEnd('\')) {
                throw 'La contraseña va en otra carpeta que la copia.'
            }
            New-Item -ItemType Directory -Force -Path $carpetaContrasena | Out-Null
            $nueva = New-Contrasena
            @(
                'Contraseña de la copia de la clave que firma ZKAPriv para la mainnet.',
                "La copia está en $Destino. Pasala a papel y guardala lejos de la copia.",
                $nueva
            ) | Set-Content -Encoding utf8 -Path $ContrasenaNueva
            Set-Item "Env:$VarCopia" $nueva
            $nueva = $null
        } else {
            Set-Item "Env:$VarCopia" (Read-ContrasenaNueva)
        }
        New-Item -ItemType Directory -Force -Path $Destino | Out-Null
        # La copia es otro PKCS12 con la misma clave, cerrado con tu contraseña.
        Invoke-Programa $Keytool @('-importkeystore', '-srckeystore', $Almacen, '-srcstoretype', 'PKCS12',
            '-srcstorepass:env', $VarClave, '-destkeystore', $destinoArchivo, '-deststoretype', 'PKCS12',
            '-deststorepass:env', $VarCopia, '-srcalias', $Alias) | Out-Null
        $original = Show-Huella $Almacen $VarClave
        $copiada = Show-Huella $destinoArchivo $VarCopia
        if ($original -ne $copiada) { throw 'La copia no tiene la misma huella que la clave.' }
        @(
            'Copia de la clave que firma ZKAPriv para la mainnet de Zoka.',
            "Huella SHA-256 del certificado: $original",
            'Se abre con la contraseña que eligió el usuario al hacerla.',
            'Restaurar en otra PC: .\scripts\clave-apk-mainnet.ps1 -Restaurar -Origen <esta carpeta>'
        ) | Set-Content -Encoding utf8 -Path (Join-Path $Destino 'LEEME.txt')
        Write-Host "Copia hecha y comprobada en $Destino. Guardá la contraseña aparte: sin ella no sirve."
    }
    elseif ($Restaurar) {
        if ((Test-Path $Almacen) -or (Test-Path $ClaveDpapi)) {
            throw "Ya hay una clave en $Carpeta. No se pisa."
        }
        $origenArchivo = Join-Path $Origen $Copia
        if (-not (Test-Path $origenArchivo)) { throw "No encuentro la copia en $origenArchivo." }
        Set-Item "Env:$VarCopia" (ConvertTo-Texto (Read-Host 'Contraseña de la copia' -AsSecureString))
        New-Item -ItemType Directory -Force -Path $Carpeta | Out-Null
        $contrasena = New-Contrasena
        Save-Contrasena $contrasena
        Set-Item "Env:$VarClave" $contrasena
        try {
            Invoke-Programa $Keytool @('-importkeystore', '-srckeystore', $origenArchivo, '-srcstoretype', 'PKCS12',
                '-srcstorepass:env', $VarCopia, '-destkeystore', $Almacen, '-deststoretype', 'PKCS12',
                '-deststorepass:env', $VarClave, '-srcalias', $Alias) | Out-Null
        } catch {
            Remove-Item -Force $ClaveDpapi -ErrorAction SilentlyContinue
            Remove-Item -Force $Almacen -ErrorAction SilentlyContinue
            throw
        }
        Show-Huella $Almacen $VarClave | Out-Null
        Write-Host "Clave restaurada en $Carpeta."
    }
} finally {
    Clear-Variables
}
