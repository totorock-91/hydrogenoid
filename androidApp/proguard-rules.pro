# Règles R8 de l'APK release (minification et réduction des ressources).
#
# Le moteur natif (libh2engine.so) exporte ses fonctions JNI sous les noms
# Java_org_hydrogenoid_core_engine_NativeBridge_<méthode> : la classe et ses
# méthodes natives doivent garder leur nom exact.
-keep class org.hydrogenoid.core.engine.NativeBridge { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Le C++ n'appelle aucune classe Java par son nom et l'appli n'utilise pas la
# réflexion : le reste peut être renommé et réduit librement. Les journaux de
# plantage restent lisibles avec le fichier mapping.txt produit à côté de l'APK.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
