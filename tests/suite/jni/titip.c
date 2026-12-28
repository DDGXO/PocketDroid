// needs: libandroid.so
// Names only libandroid as what it needs, as some libraries of Flutter plugins do: libc comes with it.
unsigned long strlen(const char *);
void *ALooper_forThread(void);
int Java_id_pocketdroid_suite_Asli_titip(void *env, void *cls) { volatile const char *s = "tujuh77"; ALooper_forThread(); return (int)strlen((const char *)s); }
