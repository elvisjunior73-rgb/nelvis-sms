# NELVIS SMS

Envoie des SMS depuis tes programmes, avec la carte SIM d'un téléphone Android à toi. Pas de fournisseur de SMS : tu paies ton forfait habituel.

[English version](README.md)

- **Serveur** : un seul fichier Python, sans dépendance. Une page web pour valider les téléphones, faire un essai et lire l'historique.
- **Téléphone** : une petite application Android de 500 lignes. Elle demande seulement le droit d'envoyer des SMS, jamais de les lire.
- **Pas de doublon** : chaque SMS porte ta propre clé. La même clé envoyée deux fois donne un seul SMS.

## Installer

1. Sur un serveur avec Docker : `git clone https://github.com/elvisjunior73-rgb/nelvis-sms && cd nelvis-sms && ./install.sh`. Le script affiche le code de la page web. Place un serveur HTTPS devant `127.0.0.1:8085`.
2. Fabrique l'application avec `android/build-apk.sh` (JDK et Android SDK), ou prends celle des essais GitHub (Actions, dernier passage, Artifacts) pour un simple test.
3. Installe-la sur le téléphone (Android 8 ou plus), tape l'adresse de ton serveur, et valide le code sur la page web.

## Limites

- Un SMS par message : 67 caractères, accents compris.
- 30 SMS par heure par défaut. Un opérateur peut bloquer une puce qui envoie en masse : vérifie ton contrat.
- Le téléphone doit rester allumé et connecté, hors économie de batterie.
- Le serveur est testé automatiquement. L'application vient d'une version utilisée sur un vrai Samsung, mais cette édition publique n'a pas été essayée sur beaucoup de modèles.

L'exemple d'appel est dans la [version anglaise](README.md). N'écris qu'à des personnes qui ont donné leur accord, et dis qui tu es.

Licence [AGPL-3.0](LICENSE). [Gratuit et payant](COMMERCIAL.md).
