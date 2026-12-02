const path = require('path')
const HTMLWebpackPlugin = require('html-webpack-plugin')
const MiniCssExtractPlugin = require('mini-css-extract-plugin')
const webpack = require('webpack')
const TsconfigPathsPlugin = require('tsconfig-paths-webpack-plugin')

module.exports = (env, argv) => {
    const envFileVars = require('dotenv').config({ path: __dirname + '/../.env', quiet: true }).parsed;
    const devMode = argv.mode === 'development'
    const defaultApiUrl = devMode ? 'http://localhost:8082' : '/'

    return {
        entry: './src/index.tsx',
        output: {
            path: path.join(__dirname, '/dist'),
            filename: 'bundle.js',
            // Remove files of earlier builds; the release JAR bundles dist/ as it is.
            clean: true,
        },
        plugins: [
            new webpack.DefinePlugin({
                'process.env.APP_API_SERVER_URL': '\'' + (process?.env?.APP_API_SERVER_URL || envFileVars?.APP_API_SERVER_URL || defaultApiUrl) + '\'',
            }),
            new HTMLWebpackPlugin({
                template: './src/index.html',
            }),
            // Emit src/theme-init.js unchanged: index.html loads it as a blocking script before
            // the first paint, and the CSP allows only same-origin script files.
            {
                apply: compiler => compiler.hooks.thisCompilation.tap('EmitThemeInit', compilation => {
                    compilation.hooks.processAssets.tap(
                        { name: 'EmitThemeInit', stage: webpack.Compilation.PROCESS_ASSETS_STAGE_ADDITIONAL },
                        () => compilation.emitAsset('theme-init.js', new webpack.sources.RawSource(
                            require('fs').readFileSync(path.join(__dirname, 'src', 'theme-init.js'), 'utf8'))),
                    )
                }),
            },
            new MiniCssExtractPlugin({
                filename: devMode ? '[name].css' : '[name].[contenthash].css',
                chunkFilename: devMode ? '[id].css' : '[id].[contenthash].css',
            }),
        ],
        devtool: devMode ? 'eval-source-map' : false,
        // watchOptions: {
        //     poll: 1000, // Check for changes every second
        // },
        // react-datepicker loads its optional date-fns-tz peer with a dynamic require.
        // The library falls back when the peer is absent, so this warning has no effect.
        ignoreWarnings: [
            { module: /node_modules[\\/]react-datepicker[\\/]/, message: /Critical dependency/ },
        ],
        devServer: {
            port: 9002,
            historyApiFallback: { index: '/', disableDotRule: true },
        },
        resolve: {
            extensions: ['.tsx', '.ts', '.js'],
            plugins: [new TsconfigPathsPlugin({})],
        },
        module: {
            rules: [
                {
                    test: /\.ts(x?)$/,
                    use: 'ts-loader',
                    exclude: /node_modules/,
                },
                {
                    test: /\.js$/,
                    exclude: /node_modules/,
                    use: {
                        loader: 'babel-loader',
                        options: {
                            presets: [
                                '@babel/preset-env',
                                '@babel/preset-react',
                            ],
                        },
                    },
                },
                {
                    test: /\.(sa|sc|c)ss$/,
                    use: [
                        MiniCssExtractPlugin.loader,
                        'css-loader',
                        'postcss-loader',
                        'sass-loader',
                    ],
                },
                {
                    test: /\.(png|jp(e*)g|svg|gif)$/,
                    use: [
                        {
                            loader: 'file-loader',
                            options: {
                                name: 'images/[hash]-[name].[ext]',
                            },
                        },
                    ],
                },
            ],
        },
    }
}
