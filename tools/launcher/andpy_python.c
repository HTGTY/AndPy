/*
 * AndPy Python launcher.
 *
 * The official Python-for-Android build ships libpython but no executable.
 * This tiny launcher turns libpython into a regular `python` command.
 * When invoked through a symlink named `pip*`, it runs `python -m pip`.
 */
#define PY_SSIZE_T_CLEAN
#include <Python.h>
#include <stdlib.h>
#include <string.h>

static const char *base_name(const char *path) {
    const char *slash = strrchr(path, '/');
    return slash ? slash + 1 : path;
}

int main(int argc, char **argv) {
    if (argc > 0 && strncmp(base_name(argv[0]), "pip", 3) == 0) {
        char **new_argv = malloc((size_t)(argc + 2) * sizeof(char *));
        if (!new_argv)
            return 1;
        new_argv[0] = argv[0];
        new_argv[1] = "-m";
        new_argv[2] = "pip";
        for (int i = 1; i < argc; i++)
            new_argv[i + 2] = argv[i];
        new_argv[argc + 2] = NULL;
        int status = Py_BytesMain(argc + 2, new_argv);
        free(new_argv);
        return status;
    }
    return Py_BytesMain(argc, argv);
}
